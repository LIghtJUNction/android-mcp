"""Check that a Magisk ZIP and its companion APK contain exactly the same pairs."""
import sys
import zipfile
import hashlib


def inventory(path, prefix):
    names = {}
    with zipfile.ZipFile(path) as archive:
        for record in archive.infolist():
            if record.is_dir() or not record.filename.startswith(prefix + 'amcp-kernel/'):
                continue
            name = record.filename[len(prefix):]
            if name in names:
                raise ValueError('Duplicate module entry')
            names[name] = hashlib.sha256(archive.read(record)).digest()
    return names


if __name__ == '__main__':
    apk = inventory(sys.argv[1], 'assets/')
    magisk = inventory(sys.argv[2], '')
    if not apk or apk != magisk or len(apk) % 3:
        raise SystemExit('Different or missing module sets')
    print(f'{len(apk) // 3} identical module pairs')
