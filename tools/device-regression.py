"""Install the debug build and run its isolated device regression cases."""

from argparse import ArgumentParser
from pathlib import Path
from subprocess import run


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    options = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    build = root / "app/build/outputs/apk"
    apks = (build / "debug/app-debug.apk", build / "androidTest/debug/app-debug-androidTest.apk")
    for apk in apks:
        if not apk.is_file():
            parser.error("Build :app:assembleDebug :app:assembleDebugAndroidTest first")
    adb = [options.adb, "-s", options.serial]
    for apk in apks:
        run(adb + ["install", "-r", str(apk)], check=True)
    report = run(
        adb + [
            "shell", "am", "instrument", "-w", "-r",
            "app.marxistlibrary.reader.debug.test/app.marxistlibrary.reader.validation.DeviceRegression",
        ],
        check=True, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    print(report.stdout, end="")
    if "INSTRUMENTATION_CODE: -1" not in report.stdout or "FAIL " in report.stdout:
        raise SystemExit(report.stderr or "Device regressions did not pass")


if __name__ == "__main__":
    main()
