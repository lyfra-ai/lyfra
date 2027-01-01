#!/usr/bin/env bash
# Call one tool on your own Lyfra relay and print the result.
#   tools/mcp.sh list                      list the tools
#   tools/mcp.sh <tool> ['<json args>']    e.g. tools/mcp.sh get_heart '{"days":7}'
# Reads the relay URL from ~/.lyfra/relay.url and the full key from relay/.secrets.
# The key is never printed.
set -euo pipefail
cd "$(dirname "$0")/.."
url=$(tr -d '[:space:]' < ~/.lyfra/relay.url)
key=$(grep -m1 '^MCP' relay/.secrets | grep -oE '[0-9a-f]{64}')
[ -n "$key" ] || { echo "no MCP key in relay/.secrets" >&2; exit 1; }
tool=${1:?usage: tools/mcp.sh list | <tool> [json args]}
if [ "$tool" = list ]; then
  body='{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
else
  args=${2:-'{}'}
  body=$(node -e 'process.stdout.write(JSON.stringify({jsonrpc:"2.0",id:1,method:"tools/call",params:{name:process.argv[1],arguments:JSON.parse(process.argv[2])}}))' "$tool" "$args")
fi
curl -sS --max-time 60 "$url/mcp/$key" \
  -H 'content-type: application/json' \
  -H 'accept: application/json, text/event-stream' \
  --data "$body" \
  | node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{const m=s.match(/^data: (.*)$/m);const j=JSON.parse(m?m[1]:s);if(j.error){console.error(JSON.stringify(j.error));process.exit(1)}const r=j.result;if(r&&r.content){for(const c of r.content)console.log(c.text??JSON.stringify(c))}else console.log(JSON.stringify(r,null,1))})'
