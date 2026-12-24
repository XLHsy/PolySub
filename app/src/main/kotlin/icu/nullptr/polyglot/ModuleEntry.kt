package icu.nullptr.polyglot

import android.app.Application
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.widget.Toast
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.util.DexKitSession
import icu.nullptr.polyglot.util.findAndHookAfter
import icu.nullptr.polyglot.util.findClass
import icu.nullptr.polyglot.util.findConstructorExact
import icu.nullptr.polyglot.util.findMethodExact
import icu.nullptr.polyglot.util.logE
import icu.nullptr.polyglot.util.logI
import icu.nullptr.polyglot.youtube.CaptionHook
import icu.nullptr.polyglot.youtube.CaptionTouchHook
import icu.nullptr.polyglot.youtube.MediaSessionHook
import icu.nullptr.polyglot.youtube.PlayerControlsHook
import icu.nullptr.polyglot.youtube.SettingsHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

lateinit var module: ModuleEntry

fun isModuleInitialized(): Boolean = ::module.isInitialized

private const val TARGET_PACKAGE = "com.google.android.youtube"
private const val TAG = "ModuleEntry"

class ModuleEntry : XposedModule() {
    lateinit var hostVersionName: String
    lateinit var hostClassLoader: ClassLoader
    lateinit var config: ConfigManager
    lateinit var res: Resources

    private val hookInstalled = AtomicBoolean(false)

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (param.processName != TARGET_PACKAGE) {
            if (apiVersion >= API_102) detach()
            return
        }

        module = this
        logI(TAG, "Loaded in framework $frameworkName API $apiVersion")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PACKAGE || !param.isFirstPackage) {
            if (apiVersion >= API_102) detach()
            return
        }
        hostClassLoader = param.classLoader

        findAndHookAfter(
            clazz = Application::class.java,
            methodName = "attach",
            Context::class.java,
        ) { chain, _ ->
            if (!hookInstalled.compareAndSet(false, true)) {
                return@findAndHookAfter
            }
            val application = chain.thisObject as Application
            val context = chain.getArg(0) as Context

            val amClass = findClass("android.content.res.AssetManager", javaClass.classLoader!!)
            val am = amClass.findConstructorExact().newInstance() as AssetManager
            amClass.findMethodExact("addAssetPath", String::class.java)
                .invoke(am, moduleApplicationInfo.sourceDir)
            @Suppress("DEPRECATION")
            res = Resources(am, context.resources.displayMetrics, context.resources.configuration)

            val packageInfo = application.packageManager.getPackageInfo(param.packageName, 0)
            hostVersionName = packageInfo.versionName!!

            PolyglotRuntime.initForHost(
                context = context,
                moduleResources = res,
                youtubeVersionName = hostVersionName,
            )
            config = PolyglotRuntime.config

            val apkLastMod = runCatching { File(application.packageCodePath).lastModified() }.getOrDefault(0L)
            val cacheTag = "${param.packageName}:${packageInfo.longVersionCode}:$apkLastMod:${BuildConfig.VERSION_CODE}:v1"
            DexKitSession(
                apkPath = application.packageCodePath,
                cacheTag = cacheTag,
                cacheDir = PolyglotRuntime.fileManager.dexKitDir,
            ).use { session ->
                val hooks = listOf(
                    SettingsHook,
                    CaptionHook,
                    PlayerControlsHook,
                    MediaSessionHook,
                    CaptionTouchHook,
                )

                var successful = 0
                var total = 0
                for (hook in hooks) {
                    total += hook.totalHooks
                    runCatching {
                        successful += hook.install(session)
                    }.onFailure { e ->
                        logE(TAG, "Error while installing hook ${hook.name}: ${e.message}")
                    }
                }

                logI(TAG, "$successful/$total hooks installed successfully (${session.statsSummary()})")

                if (successful < total) {
                    val text = res.getQuantityString(
                        R.plurals.hook_failed, total - successful, total - successful
                    )
                    Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                }
            }
        }

        logI(TAG, "Application.attach hook installed")
    }
}
