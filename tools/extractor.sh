#!/usr/bin/env bash
# Prépare la mise à jour de NewPipeExtractor, la bibliothèque qui lit YouTube. Lancé par l'action « Extracteur ».
#   prepare : s'il existe une version plus récente, modifie app/build.gradle.kts et version.json.
#   propose : pousse ces changements et ouvre la pull request, ou met à jour celle qui existe.
set -euo pipefail

upstream=https://github.com/TeamNewPipe/NewPipeExtractor
gradle=app/build.gradle.kts
bot='github-actions[bot]'
email='41898282+github-actions[bot]@users.noreply.github.com'
failed='À corriger : '

name() { python3 -c 'import json; print(json.load(open("version.json"))["versionName"])'; }
extractor() { sed -n 's/^val extractorVersion = "\(.*\)"$/\1/p' "$gradle"; }

prepare() {
    local current latest branch pr number state title author behind
    current=$(extractor)
    latest=$(git ls-remote --tags --refs "$upstream" | sed 's|.*refs/tags/||' |
        grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -n 1)
    if [[ -z $current || -z $latest ]]; then
        echo "::error::Version de l'extracteur introuvable (actuelle « $current », dernière « $latest »)."
        exit 1
    fi
    if [[ $(printf '%s\n' "$current" "$latest" | sort -V | tail -n 1) == "$current" ]]; then
        echo "L'extracteur est à jour ($current)."
        return
    fi

    branch=extracteur/$latest
    pr=$(gh api "repos/$GITHUB_REPOSITORY/pulls?state=all&head=$GITHUB_REPOSITORY_OWNER:$branch" \
        --jq '.[0] // empty | [.number, .state, .title] | @tsv')
    if [[ -n $pr ]]; then
        IFS=$'\t' read -r number state title <<< "$pr"
        if [[ $state == closed ]]; then
            echo "La pull request $number a été fermée : $latest n'est plus proposée."
            return
        fi
        # Un correctif ajouté à la main ne doit pas être écrasé.
        author=$(gh api "repos/$GITHUB_REPOSITORY/commits/$branch" --jq .commit.author.name)
        if [[ $author != "$bot" ]]; then
            echo "La pull request $number contient le travail de $author : elle reste telle quelle."
            return
        fi
        behind=$(gh api "repos/$GITHUB_REPOSITORY/compare/main...$branch" --jq .behind_by)
        if [[ $behind == 0 && $title != "$failed"* ]]; then
            echo "La pull request $number propose déjà $latest."
            return
        fi
    fi

    sed -i "s/^val extractorVersion = .*/val extractorVersion = \"$latest\"/" "$gradle"
    python3 - <<'PY'
import json

with open("version.json", encoding="utf-8") as f:
    old = json.load(f)
history = old.pop("history", [])
parts = (old["versionName"].split(".") + ["0", "0"])[:3]
parts[2] = str(int(parts[2]) + 1)
new = {
    "versionCode": old["versionCode"] + 1,
    "versionName": ".".join(parts),
    "notes": "• Mise à jour du composant qui lit YouTube, pour que la lecture continue de fonctionner.",
    "history": [old] + history,
}
with open("version.json", "w", encoding="utf-8") as f:
    json.dump(new, f, ensure_ascii=False, indent=2)
    f.write("\n")
PY
    echo "Extracteur $current -> $latest, version $(name)."
    echo "version=$latest" >> "$GITHUB_OUTPUT"
}

propose() {
    local built=$1 latest branch title body run number
    latest=$(extractor)
    branch=extracteur/$latest
    run=$GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID
    title="Version $(name) : NewPipeExtractor $latest"

    git -c user.name="$bot" -c user.email="$email" commit -qm "$title" -- "$gradle" version.json
    git push --force origin "HEAD:refs/heads/$branch"

    body="NewPipeExtractor, le composant qui lit YouTube, est sorti en [$latest]($upstream/releases/tag/$latest)."
    if [[ $built == success ]]; then
        body+=$'\n\n'"L'application [se compile]($run) avec cette version. La lecture d'une vidéo n'a pas été essayée : YouTube la refuse souvent aux serveurs de GitHub."
        body+=$'\n\n'"**Fusionnez pour publier la version $(name)** : les TV la proposeront ensuite. Pour ne pas la publier, fermez cette pull request."
    else
        title=$failed$title
        body+=$'\n\n'"**Ne fusionnez pas** : l'application [ne se compile pas]($run) avec cette version, son code doit être adapté. Un nouvel essai a lieu chaque jour."
    fi

    number=$(gh api "repos/$GITHUB_REPOSITORY/pulls?state=open&head=$GITHUB_REPOSITORY_OWNER:$branch" --jq '.[0].number // empty')
    if [[ -n $number ]]; then
        gh api -X PATCH "repos/$GITHUB_REPOSITORY/pulls/$number" -f title="$title" -f body="$body" --silent
    else
        if ! number=$(gh api "repos/$GITHUB_REPOSITORY/pulls" -f base=main -f head="$branch" \
            -f title="$title" -f body="$body" --jq .number); then
            echo "::error::Pull request refusée. Cochez « Allow GitHub Actions to create and approve pull requests » dans $GITHUB_SERVER_URL/$GITHUB_REPOSITORY/settings/actions"
            exit 1
        fi
        # C'est ce qui envoie la notification.
        gh api "repos/$GITHUB_REPOSITORY/issues/$number/assignees" -f "assignees[]=$GITHUB_REPOSITORY_OWNER" --silent || true
    fi
    echo "Pull request $number : $title"

    # Les propositions plus anciennes n'ont plus d'intérêt.
    gh api "repos/$GITHUB_REPOSITORY/pulls?state=open&per_page=100" \
        --jq '.[] | [.number, .head.ref, .head.repo.full_name] | @tsv' |
        while IFS=$'\t' read -r old ref repo; do
            if [[ $repo == "$GITHUB_REPOSITORY" && $ref == extracteur/* && $ref != "$branch" ]]; then
                gh api -X PATCH "repos/$GITHUB_REPOSITORY/pulls/$old" -f state=closed --silent
                echo "Pull request $old fermée, remplacée par $number."
            fi
        done
}

"$@"
