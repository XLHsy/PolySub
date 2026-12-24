package icu.nullptr.polyglot.youtube.settings

import icu.nullptr.polyglot.util.DexKitSession
import icu.nullptr.polyglot.util.ResolvedHookMethod
import icu.nullptr.polyglot.util.toMethod
import java.lang.reflect.Method

data class PreferenceMethods(
    val resourceLoad: Method?,
    val click: Method?,

    val resourceLoadResolved: ResolvedHookMethod?,
    val clickResolved: ResolvedHookMethod?,

    val keySetter: Method?,
    val titleSetter: Method?,
    val summarySetter: Method?,
    val addPreference: Method?,
)

fun DexKitSession.resolvePreferenceMethods(): PreferenceMethods {
    val resourceLoad = resolveMethod("pref.resource_load", includeCallers = true) { bridge ->
        bridge.findMethod {
            matcher {
                returnType("void")
                usingEqStrings(PREFERENCE_RESOURCE_LOAD_ERROR)
            }
        }.singleOrNull()
    }

    val click = resolveMethod("pref.click", includeCallers = true) { bridge ->
        bridge.findMethod {
            matcher {
                declaredClass(PREFERENCE_CLASS_NAME)
                returnType("void")
                paramTypes("android.view.View")
            }
        }.singleOrNull()
    }

    val keySetter = resolveMethod("pref.key_setter", includeCallers = false) { bridge ->
        bridge.findMethod {
            matcher {
                declaredClass(PREFERENCE_CLASS_NAME)
                returnType("void")
                paramTypes("java.lang.String")
                usingEqStrings(PREFERENCE_KEY_ERROR)
            }
        }.singleOrNull()
    }

    val summarySetter = resolveMethod("pref.summary_setter", includeCallers = false) { bridge ->
        bridge.findMethod {
            matcher {
                declaredClass(PREFERENCE_CLASS_NAME)
                returnType("void")
                paramTypes("java.lang.CharSequence")
                usingEqStrings(PREFERENCE_SUMMARY_PROVIDER_ERROR)
            }
        }.singleOrNull()
    }

    val summaryMethod = summarySetter?.method
    val titleSetter = resolveMethod("pref.title_setter", includeCallers = false) { bridge ->
        bridge.findMethod {
            matcher {
                declaredClass(PREFERENCE_CLASS_NAME)
                returnType("void")
                paramTypes("java.lang.CharSequence")
            }
        }.singleOrNull { md ->
            runCatching { md.toMethod() }.getOrNull() != summaryMethod
        }
    }

    val addPreference = resolveMethod("pref.add_preference", includeCallers = false) { bridge ->
        bridge.findMethod {
            matcher {
                declaredClass(PREFERENCE_GROUP_CLASS_NAME)
                returnType("void")
                paramTypes(PREFERENCE_CLASS_NAME)
                usingStrings(PREFERENCE_DUPLICATED_KEY_PREFIX)
            }
        }.singleOrNull()
    }

    return PreferenceMethods(
        resourceLoad = resourceLoad?.method,
        click = click?.method,
        resourceLoadResolved = resourceLoad,
        clickResolved = click,
        keySetter = keySetter?.method,
        titleSetter = titleSetter?.method,
        summarySetter = summaryMethod,
        addPreference = addPreference?.method,
    )
}
