#!/bin/sh
# Inline engine.js into page.html -> index.html (the published single file), stamping the build date
# and commit for the version line in Settings. Also writes docs/daily/ for GitHub Pages (the landing
# page shared Daily links point to, from link.html). The game itself isn't published for browsers.
cd "$(dirname "$0")" && BUILD="$(date -u +%Y-%m-%d)$(git rev-parse --short HEAD 2>/dev/null | sed 's/^/ · /')" python3 -c "
import os
s=open('page.html').read(); e=open('engine.js').read()
game=s.replace('/*ENGINE*/', e).replace('__WEB_BUILD__', os.environ['BUILD'])
open('index.html','w').write(game)
os.makedirs('../docs/daily', exist_ok=True)
open('../docs/daily/index.html','w').write(open('link.html').read().replace('/*ENGINE*/', e))"
