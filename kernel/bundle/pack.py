#!/usr/bin/env python3
"""Build the Android MCP asset tree from complete, verified GKI CI outputs."""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

VERIFY = Path(__file__).resolve().parents[1] / 'ci' / 'verify-gki.py'
spec = importlib.util.spec_from_file_location('verify_gki', VERIFY)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)

NAMES = ('amcp_session', 'amcp_broker')
FILES = {name + '.ko' for name in NAMES} | {'manifest.xml', 'metadata.json'}
RELEASE = re.compile(r'(\d+\.\d+)\.\d+(?:-(?:4|16|64)k)?-(android\d+)-(\d+)(?:[+]|[-+][A-Za-z0-9._+-]+)?')
SHA = re.compile(r'[0-9a-f]{64}')


def check(ok, why):
    if not ok:
        raise ValueError(why)


def files_for(path):
    hashes = {}
    for row in (path / 'SHA256SUMS').read_text('ascii').splitlines():
        digest, file = row.split()
        check(file in FILES and file not in hashes and SHA.fullmatch(digest), 'Bad checksum record')
        item = path / file
        check(not item.is_symlink() and item.is_file(), 'Expected regular file: ' + file)
        check(item.stat().st_size <= 16 * 1024 * 1024, 'Artifact too large: ' + file)
        check(hashlib.sha256(item.read_bytes()).hexdigest() == digest, 'Digest mismatch: ' + file)
        hashes[file] = digest
    check(hashes.keys() == FILES, 'Incomplete module pair or build metadata')
    return hashes


def modinfo(path, key):
    return subprocess.check_output(['modinfo', '-F', key, str(path)], text=True).strip()


def identity(path, metadata):
    branch = metadata['branch']
    check(metadata['arch'] == 'arm64', 'Unsupported architecture')
    check(re.fullmatch(r'android[0-9]+-\d+\.\d+', branch), 'Invalid branch')
    check(all(re.fullmatch('[0-9a-f]{40}', metadata[key]) for key in ('sourceCommit', 'kernelCommit')),
          'Expected full revision IDs')
    inspect = {}
    pages = set()
    for name in NAMES:
        ko = path / (name + '.ko')
        info = verify.inspect(ko, branch)
        check(info == metadata['modules'][name], 'Stale module metadata')
        check(info['depends'] == ([] if name == NAMES[0] else [NAMES[0]]), 'Unexpected dependency')
        check(modinfo(ko, 'amcp_abi') == '1', 'Incompatible protocol')
        shift = modinfo(ko, 'amcp_page_shift')
        check(shift in ('12', '14', '16'), 'Unknown page size')
        pages.add(1 << int(shift))
        inspect[name] = info['vermagic']
    check(len(set(inspect.values())) == 1 and len(pages) == 1, 'Inconsistent module pair')
    release, *flags = inspect[NAMES[0]].split()
    match = RELEASE.fullmatch(release)
    check(match and branch == match[2] + '-' + match[1], 'Missing or inconsistent Android KMI: ' + release)
    marker = re.search(r'-(4|16|64)k-android', release)
    check(not marker or 1024 * int(marker[1]) in pages, 'Page size differs from release')
    check('modversions' in flags and 'aarch64' in flags, 'Expected versioned arm64 GKI')
    return f'{match[1]}-{match[2]}-{match[3]}/arm64-{pages.pop()}'


def pack(inputs, assets, expected_source=None):
    paths = sorted(p.parent for p in inputs.glob('*/metadata.json'))
    check(paths, 'No GKI build outputs found')
    check(set(paths) == {p for p in inputs.iterdir() if p.is_dir()}, 'Incomplete input directory')
    out = assets / 'amcp-kernel'
    assets.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=assets) as staging:
        root = Path(staging) / 'amcp-kernel'
        for path in paths:
            hashes = files_for(path)
            data = json.loads((path / 'metadata.json').read_text())
            key = identity(path, data)
            expected_source = expected_source or data['sourceCommit']
            check(data['sourceCommit'] == expected_source, 'Different Android MCP revisions')
            dest = root / '1' / key
            check(not dest.exists(), 'Duplicate KMI and page size: ' + key)
            dest.mkdir(parents=True)
            for name in NAMES:
                file = name + '.ko'
                shutil.copyfile(path / file, dest / file)
                check(hashlib.sha256((dest / file).read_bytes()).hexdigest() == hashes[file], 'Input changed')
            (dest / 'sha256').write_text(''.join(hashes[n + '.ko'] + '\n' for n in NAMES), 'ascii')
            print(f"{key}  {data['kernelCommit']}")
        if out.exists():
            shutil.rmtree(out)
        root.rename(out)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('inputs', type=Path)
    parser.add_argument('assets', type=Path)
    parser.add_argument('--source')
    args = parser.parse_args()
    pack(args.inputs, args.assets, args.source)
