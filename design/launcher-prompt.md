# 月流 · 桌面图标

薄荷色月牙托起漫画分格与翻页，辅以淡紫色星芒和深靛夜色底板。应用内不在图标上加文字，以免小尺寸下失去辨识度。

前景母版：`tpc-emblem.png`。下列提示词用于内置 ImageGen（透明背景）：

> Use case: logo-brand. Generate a single premium ACG-inspired launcher emblem for the manga reader 月流 / TPC (TsukiPageCurrent). An immediately readable cool ivory-celadon crescent moon merging into two or three flipping manga pages, with a tiny four-point lavender glint tucked into the upper right as a small accent. Energetic asymmetrical diagonal from lower left to upper right, but the whole combined silhouette is centered and optically balanced; the moon cradles the pages, no detached book below it. Japanese anime cel-shading and clean geometric editorial-logo design: bold broad shapes, crisp edges, purposeful dark indigo shadow cuts, mint/ice-white focal highlight, sparse lavender accent, two or three solid shadow levels. Modern and sophisticated, not cute or glossy. One single isolated logo glyph on a TRANSPARENT square canvas, with generous transparent margin on all sides. No tile, no enclosing shape or background of any color, no scene, no drop shadow beyond the symbol, no letters, no typography, no characters, no mockup, no watermark. Must stay legible at 48 pixels: no fine textures, no halftone dots or thin decorative lines, clean silhouette.

用 Windows PowerShell 运行 `.\design\export-launcher.ps1` 可从母版重建 Android 位图与展示 PNG。新版桌面图标按 [Android 自适应图标指南](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive)保留安全区，主题图标使用单独绘制的单色矢量轮廓。
