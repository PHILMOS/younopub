#!/usr/bin/env bash
# Met l'APK et version.json sur la branche `apk`, où l'application cherche ses mises à jour.
# Ne fait rien si cette version y est déjà. Lancé par l'action « APK » sur la branche main.
set -euo pipefail
apk=$1

code() { python3 -c 'import json,sys; print(json.load(sys.stdin)["versionCode"])'; }
new=$(code < version.json)

if git ls-remote --exit-code origin refs/heads/apk > /dev/null; then
    git fetch --depth 1 origin apk
    parent=(-p FETCH_HEAD)
    old=$(git show FETCH_HEAD:version.json | code)
else
    parent=()
    old=0
fi
if (( new <= old )); then
    echo "La version $new n'est pas plus récente que la version publiée ($old) : rien à publier."
    exit 0
fi

tree=$(printf '100644 blob %s\t%s\n' \
    "$(git hash-object -w version.json)" version.json \
    "$(git hash-object -w "$apk")" younopub.apk | git mktree)
name=$(python3 -c 'import json; print(json.load(open("version.json"))["versionName"])')
commit=$(git commit-tree "$tree" "${parent[@]}" -m "Version $name")
git push origin "$commit:refs/heads/apk"
echo "Version $name publiée."
