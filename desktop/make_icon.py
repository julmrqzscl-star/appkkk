import os
import sys
from pathlib import Path
from PIL import Image


def main() -> None:
    png_arg = sys.argv[1] if len(sys.argv) > 1 else os.environ.get("BITSAJE_PNG", "")
    if not png_arg or not Path(png_arg).exists():
        raise FileNotFoundError(f"PNG not found: {png_arg}")

    src = Image.open(png_arg).convert("RGBA")
    src.thumbnail((232, 232), Image.Resampling.LANCZOS)

    canvas = Image.new("RGBA", (256, 256), (8, 9, 11, 255))
    x = (256 - src.width) // 2
    y = (256 - src.height) // 2
    canvas.paste(src, (x, y), src)

    out_path = Path(__file__).resolve().parent / "bitsaje.ico"
    canvas.save(
        out_path,
        format="ICO",
        sizes=[(256, 256), (128, 128), (64, 64), (32, 32), (16, 16)],
    )


if __name__ == "__main__":
    main()
