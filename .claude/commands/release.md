---
description: Ship a new erupt version — merge develop→master on erupt/erupt-web, tag them with the changelog from erupt-docs, tag erupt-cube/erupt-flow/erupt-tenant/erupt-iam/erupt-insight, cut the previous line's maintenance branch, publish a GitHub Release for every tag
argument-hint: <version, e.g. 2.4.0>
allowed-tools: Bash, Read, Grep
---

# erupt release SOP

Release version: **$ARGUMENTS** (call it `VER` below).

If no version was given above, read it from `<version>` in `erupt/pom.xml` and ask the user to confirm.

Publishing to Maven Central and pushing the Docker image (`erupt-deploy/erupt-docker/deploy.sh`,
`erupts/erupt:VER` and `:latest` on Docker Hub) are done by the user, not by this command — but the final
report must remind the user of both, with the current state of each.

Repos are siblings under `~/Code`:

| Repo | Branches | What happens |
|------|----------|--------------|
| `erupt` | develop → master | merge, tag `VER` with the changelog, maintenance branch, release |
| `erupt-web` | develop → master | merge, tag `VER` with the changelog, maintenance branch, release |
| `erupt-cube` | main | tag `VER`, release |
| `erupt-flow` | main | tag `VER`, release |
| `erupt-tenant` | master | tag `VER`, release |
| `erupt-iam` | master | tag `VER`, release (commercial module, private repo) |
| `erupt-insight` | main | tag `VER`, release (commercial module, private repo) |

## Step 1 — merge and tag

### 1.1 Preflight (read-only, stop on any red check)

- `gh auth status` succeeds.
- Every repo above has a clean working tree, is on the branch in the table and is level with its remote
  after `git fetch`. Untracked `.flattened-pom.xml` files do not count.
- Tag `VER` exists neither locally nor on `origin` (`git ls-remote --tags origin VER`) in any repo.
- `erupt-cube`, `erupt-flow`, `erupt-tenant`, `erupt-iam` and `erupt-insight` already depend on erupt `VER` in their
  `pom.xml`, and each has commits since its previous tag
  (`git log --oneline $(git describe --tags --abbrev=0)..HEAD`; a repo with no tag yet passes).
- `~/Code/erupt-docs/en/guide/changelog.md` has a `## VER (` section. Read the local file as it is; do
  not pull or edit erupt-docs. If the section is missing, stop and ask the user.

### 1.2 Extract the changelog

Take the section from `## VER (` up to the next `## <digit>` heading, turn the docs-relative links into
absolute ones, and put the version line on top:

```bash
DOCS=~/Code/erupt-docs/en/guide/changelog.md
NOTES=<scratchpad>/release-notes-$VER.md
awk -v v="$VER" 'index($0, "## " v " (") == 1 {f = 1; print "erupt " substr($0, 4); next}
                 f && /^## [0-9]/ {exit} f' "$DOCS" \
  | sed -E 's#<Badge [^>]*text="([^"]*)"[^>]*/>#(\1)#; s#\]\(/(en|zh)/#](https://docs.erupt.xyz/\1/#g' > "$NOTES"
```

Show the user the first lines of `$NOTES` and its line count.

### 1.3 Merge develop → master (erupt, erupt-web)

For each of the two repos, through a pull request, never a direct push to master:

```bash
gh pr create --repo <owner/repo> --base master --head develop --title "erupt $VER" --body-file "$NOTES"
gh pr view <number> --json mergeable,mergeStateStatus
gh pr merge <number> --merge          # merge commit; never --delete-branch, develop stays
git checkout master && git pull && git checkout develop
```

If the PR is not mergeable (conflicts, failing required checks), stop and report — do not resolve
conflicts on master by hand without the user.

### 1.4 Tag

**Confirm with the user before pushing any tag** — tags on public remotes are the point of no return.
Show the commit each tag will point at.

- `erupt`, `erupt-web`: annotated tag on the master merge commit, message = the changelog.
  `--cleanup=verbatim` is required, otherwise git drops the `###` headings as comments.

  ```bash
  git tag -a "$VER" origin/master --cleanup=verbatim -F "$NOTES"
  git push origin "$VER"
  ```

- `erupt-cube`, `erupt-flow`, `erupt-tenant`, `erupt-iam`, `erupt-insight`: annotated tag on the current HEAD of their branch.

  ```bash
  git tag -a "$VER" -m "<repo> $VER"
  git push origin "$VER"
  ```

Tags are `VER` without a `v` prefix.

`erupt-flow` also has a Gitee push URL with no credentials on this machine; that push fails and is
ignored — only GitHub counts.

### 1.5 Maintenance branch for the previous line (erupt, erupt-web)

Only when `VER` opens a new line, i.e. it is a major or minor release (`x.y.0`); a patch release
(`x.y.z`, z > 0) skips this step.

Name the branch after the line being left behind, with a literal `x` for the patch: releasing `2.5.0`
creates `2.4.x`. It points at the last master commit before this release's merge, which is the first
parent of the merge commit from 1.3. Skip a repo whose branch already exists.

```bash
MERGE=<merge commit from 1.3>
git push origin "$(git rev-parse "$MERGE^1"):refs/heads/$PREV_LINE"      # PREV_LINE=2.4.x
```

### 1.6 GitHub Releases

A tag alone is not a release: every repo that got a tag gets a GitHub Release with the same name,
and `VER` is marked latest.

- `erupt`, `erupt-web`: the body is the changelog without its first line (the version heading is the
  release title already), with the VitePress containers turned into what GitHub renders and the
  in-page anchors made absolute:

  ```bash
  BODY=<scratchpad>/release-body-$VER.md
  sed '1d' "$NOTES" \
    | sed -E 's#\]\(\#([a-z0-9-]+)\)#](https://docs.erupt.xyz/en/guide/changelog\#\1)#g' \
    | awk '/^:::warning/ {w = 1; t = $0; sub(/^:::warning ?/, "", t); print "> [!WARNING]"
                          if (t != "") print "> **" t "**"; next}
           /^::: details/ {d = 1; t = $0; sub(/^::: details ?/, "", t)
                           print "<details>"; print "<summary>" t "</summary>"; print ""; next}
           /^:::[[:space:]]*$/ {if (d) {print ""; print "</details>"} w = 0; d = 0; next}
           w {print "> " $0; next} {print}' \
    | sed '1{/^$/d;}' > "$BODY"
  grep -c ':::' "$BODY"      # must be 0
  gh release create "$VER" --repo <owner/repo> --verify-tag --title "$VER" --notes-file "$BODY" --latest
  ```

- `erupt-cube`, `erupt-flow`, `erupt-tenant`, `erupt-iam`, `erupt-insight`: generated notes since the previous tag
  (leave `--notes-start-tag` out for a repo's first tag).

  ```bash
  gh release create "$VER" --repo <owner/repo> --verify-tag --title "$VER" --generate-notes \
    --notes-start-tag <previous tag> --latest
  ```

When back-filling a release for an older tag, pass `--latest=false` so it does not take the badge.

## Rules

- The commercial modules (`erupt-cube`, `erupt-flow`, `erupt-tenant`, `erupt-iam`, `erupt-insight`) never go to
  Maven Central, and their root `pom.xml` keeps its proprietary `<licenses>`.
- One version per run; never re-tag with another number to "get a clean one".
- Never `--force` push, delete or move a tag. If a tag went out wrong, tell the user and let them decide.
- Chinese is fine in the conversation; PR titles, commit and tag messages stay English.

## Final report

Version, the two merge PR links and merge commits, a table of repo → tag → commit → pushed → release
link, and the maintenance branches created (or why none).

Then the reminders, each with what is live right now:

- Maven Central: `curl -s -o /dev/null -w '%{http_code}' https://repo1.maven.org/maven2/xyz/erupt/erupt-spring-boot-starter/$VER/erupt-spring-boot-starter-$VER.pom`
  (200 = published).
- Docker Hub: the newest tags from `https://hub.docker.com/v2/repositories/erupts/erupt/tags?page_size=5`.
  The image builds from the released artifacts, so it comes after Maven Central (or on a machine that has
  `VER` installed locally).
