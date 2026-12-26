#!/usr/bin/env python3
"""Puts small copies of the pictures in the log, for whoever can read the log but can't download the pictures:
  python3 phone/pictures.py print                on GitHub, after the test. Needs Pillow.
  python3 phone/pictures.py read <log> <folder>  takes them out of a saved log again."""
import base64, io, re, sys
from pathlib import Path

def show():
    from PIL import Image
    print('::group::Small copies of the pictures, for phone/pictures.py')
    for f in sorted((Path(__file__).parent / 'shots').glob('*.png')):
        try: p = Image.open(f).convert('RGB')
        except Exception as e: print(f'{f.name} could not be opened: {e}'); continue
        p.thumbnail((540, 1260)); b = io.BytesIO(); p.save(b, 'WEBP', quality=60)
        t = base64.b64encode(b.getvalue()).decode()
        for i in range(0, len(t), 4000): print(f'picture {f.stem} {t[i:i + 4000]}')
    print('::endgroup::')

def read(log, folder):
    found = {}
    # Only names and letters that show() writes, so a log can't choose where a file goes.
    for name, t in re.findall(r'picture ([\w-]+) ([A-Za-z0-9+/=]+)\s*$', Path(log).read_text(errors='replace'), re.M): found[name] = found.get(name, '') + t
    Path(folder).mkdir(parents=True, exist_ok=True)
    for name, t in found.items(): (Path(folder) / f'{name}.webp').write_bytes(base64.b64decode(t))
    print(f'{len(found)} pictures:', *found)

if __name__ == '__main__': show() if sys.argv[1] == 'print' else read(*sys.argv[2:4])
