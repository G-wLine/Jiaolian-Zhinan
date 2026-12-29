"""Read and validate the version declared by the Android source."""
import re
from pathlib import Path

PACKAGE = "com.example.jiaolian"
CERT = "8cae20207118b5ac0cb535c380f73f1bf5b30d094cc1235b1b1b1230e1c855e0"

VERSION = r"[0-9]+[.][0-9]+[.][0-9]+(?:_beta[.][1-9][0-9]*)?"

def metadata():
    src = Path("jiaolian-android/app/build.gradle").read_text(encoding="utf-8")
    config = src.split("defaultConfig {",1)[1].split("compileOptions",1)[0]
    def one(pattern):
        return re.findall(pattern, config)[0]
    return (one(rf"\bversionName\s+\"({VERSION})\""),
            int(one(r"\bversionCode\s+(\d+)")), int(one(r"\bminSdk\s+(\d+)")))

if __name__ == "__main__":
    print(*metadata(), PACKAGE, CERT)
