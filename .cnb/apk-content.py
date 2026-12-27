"""Check that signing/aligning did not alter the tested APK payload."""
import hashlib
import re
import sys
import zipfile

SIGNATURE = re.compile(r"META-INF/(?:MANIFEST[.]MF|[^/]+[.](?:SF|RSA|DSA|EC)|SIG-[^/]+)", re.I)
MAX_CONTENT = 256 << 20


def payload(path):
    with zipfile.ZipFile(path) as apk:
        entries = apk.infolist()
        names = [e.filename for e in entries]
        if (len(names) != len(set(names)) or len(entries) > 10000
                or sum(e.file_size for e in entries) > MAX_CONTENT
                or "AndroidManifest.xml" not in names or "classes.dex" not in names):
            raise ValueError("Invalid or ambiguous APK entry list")
        data = {}
        for entry in entries:
            if entry.is_dir() or SIGNATURE.fullmatch(entry.filename):
                continue
            # Android's DEX/resources may need their original compression mode.
            with apk.open(entry) as stream:
                digest = hashlib.sha256()
                for block in iter(lambda: stream.read(65536), b""):
                    digest.update(block)
            data[entry.filename] = (entry.compress_type, entry.file_size, digest.hexdigest())
        return data


def identical(unsigned, signed):
    return payload(unsigned) == payload(signed)


if __name__ == "__main__":
    try:
        ok = len(sys.argv) == 3 and identical(*sys.argv[1:])
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile):
        ok = False
    if not ok:
        sys.exit("The signed APK payload differs from the tested unsigned APK.")
