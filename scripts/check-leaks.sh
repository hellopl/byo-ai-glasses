#!/usr/bin/env bash
# git pre-push hook: stops a push that would publish something private. Install it in a clone:
#   cp scripts/check-leaks.sh .git/hooks/pre-push
# A copy, not a link: a link stops working, silently, on a branch without this file.
# Private words, one regex per line, live outside the repository: .git/info/private-words.txt. No list, no push.
# A private remote needs no check: git config --add leakcheck.skip <url>
set -uo pipefail
remote=$1 url=$2
git config --get-all leakcheck.skip | grep -qxF "$url" && exit 0
words=$(git rev-parse --git-common-dir)/info/private-words.txt
[ -s "$words" ] || { echo "✗ $words is missing: nothing to check against, not pushing"; exit 1; }
list=$(mktemp); trap 'rm -f "$list"' EXIT
grep -vE '^(#|$)' "$words" > "$list"
gitleaks=$(git config leakcheck.gitleaks || command -v gitleaks)
[ -x "$gitleaks" ] || { echo "✗ gitleaks not found (git config leakcheck.gitleaks <path>), secrets cannot be checked"; exit 1; }
# Notes and local settings that must never be committed, whatever is in them.
files='(^|/)(STATUS|CLAUDE|RESEARCH|REVIEW[^/]*)\.md$|(^|/)\.env$|(^|/)\.env\.[^e]|(^|/)\.(ha-)?token$|^server/(local|workdir)/|\.(jsonl|log|p12|apk|bak[^/]*)$|(^|/)stress\.txt$'
none=$(git hash-object --stdin </dev/null | tr '0-9a-f' '0')
bad=0
say() { echo "✗ $(git log -1 --format='%h %s' "$1" | cut -c1-70): $2"; bad=1; }
while read -r _ sha ref old; do
  [ "$sha" = "$none" ] && continue
  if [ "$old" != "$none" ] && git cat-file -e "$old" 2>/dev/null; then range=("$old..$sha"); else range=("$sha" --not "--remotes=$remote"); fi
  while read -r c; do
    [ -n "$c" ] || continue
    # Every commit, not only the last state: what was added and removed again stays in the history.
    hit=$(git show -m --format= --unified=0 --no-color --text "$c" | grep -aE '^\+' | grep -anoiE -f "$list" | cut -d: -f2- | sort -u | head -5 | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "private words: $hit"
    hit=$(git show -s --format='%an%n%ae%n%cn%n%ce%n%B' "$c" | grep -oiE -f "$list" | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "private words in the message or the author: $hit"
    hit=$(git show -s --format='%ae%n%ce' "$c" | grep -vE '@users\.noreply\.github\.com$|^noreply@github\.com$' | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "address of the author: $hit"
    hit=$(git show -m --format= --name-only --diff-filter=d "$c" | grep -E "$files" | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "files that stay local: $hit"
    hit=$(git show -m --format= --name-only "$c" | grep -oiE -f "$list" | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "private words in file names: $hit"
  done < <(git rev-list "${range[@]}")
  "$gitleaks" git --no-banner --redact --log-level error --log-opts="${range[*]}" . || { echo "✗ gitleaks: a secret in $ref"; bad=1; }
done
[ "$bad" = 0 ] || { echo "Nothing was pushed to $url. Fix the commits themselves: a later commit does not remove it from the history."; exit 1; }
