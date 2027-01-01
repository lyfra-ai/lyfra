#!/usr/bin/env bash
# Claude Code hook (SessionStart + UserPromptSubmit): every time we talk, list open Lyfra feedback
# reports so Claude works on them. Prints nothing outside this repo or when there are none.
dir="$(cd "$(dirname "$0")/.." && pwd)"
case "${CLAUDE_PROJECT_DIR:-$PWD}" in "$dir"*) ;; *) exit 0 ;; esac
out="$(cd "$dir" && timeout 15 node tools/feedback.mjs pending 2>/dev/null)" || exit 0
summary="$(printf '%s' "$out" | node -e '
let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{const a=JSON.parse(s);if(!a.length)return;
console.log(`Feedback watcher: ${a.length} open Lyfra report(s). Work on them (fix, test, release, deploy, close with feedback.mjs done):`);
for(const r of a)console.log(`- #${r.number} ${r.title} (${r.url})`);}catch{}})')"
[ -n "$summary" ] && printf '%s\n' "$summary"
exit 0
