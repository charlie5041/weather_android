"""把導航情境的檢查結果寫進 Actions 摘要，截圖縮成小 JPEG 以 base64 印在 log（在不能下載 artifact 的環境也能看）。"""
import base64
import io
import os
import pathlib
import sys

from_dir = pathlib.Path(sys.argv[1])
if not from_dir.exists():
    print("沒有輸出")
    sys.exit(0)

try:
    from PIL import Image
except ImportError:
    os.system(f"{sys.executable} -m pip install -q pillow")
    from PIL import Image

summary = []
note = os.environ.get("NOTE", "").strip()
if note:
    summary.append(f"備註：{note}\n")
for scenario in sorted(p for p in from_dir.iterdir() if p.is_dir()):
    timeline = scenario / "timeline.txt"
    lines = timeline.read_text(encoding="utf-8").splitlines() if timeline.exists() else []
    checks = [l for l in lines if "CHECK " in l]
    instrument = (scenario / "instrument.txt")
    crashed = instrument.exists() and ("FAILURES!!!" in instrument.read_text(errors="ignore") or "Process crashed" in instrument.read_text(errors="ignore"))
    summary.append(f"### {scenario.name}{'（測試程式出錯）' if crashed else ''}")
    summary += [f"- {c.split('CHECK ', 1)[1]}" for c in checks] or ["- 沒有檢查結果"]
    print(f"::group::{scenario.name} timeline")
    print("\n".join(lines))
    if instrument.exists():
        print(instrument.read_text(errors="ignore")[-3000:])
    print("::endgroup::")
    for shot in sorted(scenario.glob("*.png")):
        im = Image.open(shot).convert("RGB")
        im = im.resize((400, int(im.height * 400 / im.width)))
        buf = io.BytesIO()
        im.save(buf, "JPEG", quality=62)
        print("SCREENSHOT_B64", f"{scenario.name}/{shot.name}", base64.b64encode(buf.getvalue()).decode())

out = os.environ.get("GITHUB_STEP_SUMMARY")
if out:
    with open(out, "a", encoding="utf-8") as f:
        f.write("## 導航畫面模擬器測試\n\n" + "\n".join(summary) + "\n")
print("\n".join(summary))
