#!/usr/bin/env python3
"""Puts config/settings.html into src/pkjs/config.js (the page is a string there: PebbleKit JS can't load files)."""
import json, pathlib, re
here = pathlib.Path(__file__).parent
html = (here / 'settings.html').read_text().rstrip('\n')
js = here.parent / 'src' / 'pkjs' / 'config.js'
text = js.read_text()
js.write_text(re.sub(r'^var page = .*;$', lambda m: 'var page = ' + json.dumps(html) + ';', text, count=1, flags=re.M))
