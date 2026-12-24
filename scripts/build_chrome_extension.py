"""Syncs single-source-of-truth assets from Android into chrome-extension/,
renders crisp PolySub PNG icons, and packages release/polysub-chrome-v1.1.0.zip."""

import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID_ASSETS = ROOT / "app" / "src" / "main" / "assets"
EXT_DIR = ROOT / "chrome-extension"
EXT_ASSETS = EXT_DIR / "assets"
EXT_ICONS = EXT_DIR / "icons"
RELEASE_DIR = ROOT / "release"

JAVA_ICON_RENDERER = r'''
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class RenderIcons {
    public static void main(String[] args) throws Exception {
        File outDir = new File(args[0]);
        outDir.mkdirs();
        int[] sizes = {16, 32, 48, 128};
        for (int sz : sizes) {
            BufferedImage img = new BufferedImage(sz, sz, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            double s = sz / 108.0;
            g.scale(s, s);

            // Outer white circular badge with subtle dark backdrop for contrast on any toolbar theme
            g.setColor(new Color(0x0F1117));
            g.fill(new Ellipse2D.Double(4, 4, 100, 100));
            g.setColor(new Color(0xF8FAFC));
            g.fill(new Ellipse2D.Double(10, 10, 88, 88));

            // Dual language arcs (cyan & amber)
            g.setStroke(new BasicStroke(4.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x22D3EE));
            Path2D topArc = new Path2D.Double();
            topArc.moveTo(22, 56);
            topArc.curveTo(26, 32, 74, 21, 86, 43);
            g.draw(topArc);

            g.setColor(new Color(0xE5A93B));
            Path2D botArc = new Path2D.Double();
            botArc.moveTo(20, 55);
            botArc.curveTo(28, 82, 75, 88, 89, 64);
            g.draw(botArc);

            // Red play capsule
            g.setColor(new Color(0xEF233C));
            g.fill(new RoundRectangle2D.Double(28, 25, 52, 31, 14, 14));
            g.setColor(Color.WHITE);
            Path2D tri = new Path2D.Double();
            tri.moveTo(47, 33.5);
            tri.lineTo(65, 40.5);
            tri.lineTo(47, 47.5);
            tri.closePath();
            g.fill(tri);

            // Dark subtitle pill + bilingual bars
            g.setColor(new Color(0x101820));
            g.fill(new RoundRectangle2D.Double(23, 61, 62, 21, 18, 18));
            g.setColor(new Color(0x22D3EE));
            g.fill(new RoundRectangle2D.Double(34, 66.5, 19, 3.8, 2, 2));
            g.setColor(new Color(0xA78BFA));
            g.fill(new RoundRectangle2D.Double(57, 66.5, 15, 3.8, 2, 2));
            g.setColor(new Color(0xFBBF24));
            g.fill(new RoundRectangle2D.Double(34, 73.5, 38, 3.8, 2, 2));

            g.dispose();
            ImageIO.write(img, "png", new File(outDir, "icon-" + sz + ".png"));
        }
    }
}
'''


def sync_assets():
    EXT_ASSETS.mkdir(parents=True, exist_ok=True)
    files = [
        "ielts_zhenjing.tsv",
        "ielts_vocab.tsv",
        "ielts_synonyms.tsv",
        "vocab_test_bank.tsv",
        "tv_packs_builtin.json",
    ]
    for name in files:
        src = ANDROID_ASSETS / name
        dst = EXT_ASSETS / name
        if not src.exists():
            raise FileNotFoundError(f"Missing Android asset: {src}")
        shutil.copy2(src, dst)
        print(f"Synced {name} ({dst.stat().st_size:,} bytes)")


def render_icons():
    EXT_ICONS.mkdir(parents=True, exist_ok=True)
    java_exe = r"C:\Program Files\Android\Android Studio\jbr\bin\java.exe"
    with tempfile.TemporaryDirectory() as td:
        src = Path(td) / "RenderIcons.java"
        src.write_text(JAVA_ICON_RENDERER, encoding="utf-8")
        subprocess.check_call([java_exe, str(src), str(EXT_ICONS)])
    for sz in (16, 32, 48, 128):
        p = EXT_ICONS / f"icon-{sz}.png"
        print(f"Rendered {p.name} ({p.stat().st_size:,} bytes)")


def package_zip():
    RELEASE_DIR.mkdir(parents=True, exist_ok=True)
    zip_path = RELEASE_DIR / "polysub-chrome-v1.1.0.zip"
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for file in sorted(EXT_DIR.rglob("*")):
            if file.is_dir():
                continue
            rel = file.relative_to(EXT_DIR).as_posix()
            if rel.startswith(".") or rel.endswith(".pem") or "/tests/" in f"/{rel}":
                continue
            zf.write(file, rel)
    print(f"Packaged {zip_path} ({zip_path.stat().st_size:,} bytes)")


if __name__ == "__main__":
    sync_assets()
    render_icons()
    if (EXT_DIR / "manifest.json").exists():
        package_zip()
