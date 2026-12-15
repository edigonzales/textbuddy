#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../../.."
plugin=prototypes/rrb/euro-office
node frontend/node_modules/typescript/bin/tsc -p "$plugin"
node frontend/node_modules/vite/bin/vite.js build --config "$plugin/vite.config.mjs"

cd build/rrb-euro-office
# The desktop installation can have an empty sdkjs-plugins/v1 folder.
revision=886b21ad311e8bde5dd0e5a41011c774c14b620d
curl -fsSL --max-time 30 --retry 2 "https://raw.githubusercontent.com/Euro-Office/plugins/$revision/sdkjs-plugins/v1/plugins.js" -o plugins.js
curl -fsSL --max-time 30 --retry 2 https://www.apache.org/licenses/LICENSE-2.0.txt -o LICENSE-plugins.txt
shasum -a 256 -c <<'SUMS'
25a35bc1bbe734d33fa915b7b8c36452e0c62450369b215d9596e8eaddb72f98  plugins.js
cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30  LICENSE-plugins.txt
SUMS
cp ../../LICENSE .
zip -q -FS ../textbuddy.plugin config.json index.html icon.svg panel.css panel.js plugins.js LICENSE LICENSE-plugins.txt
