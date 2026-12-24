#!/bin/sh
# The remote half of a release for scripts/release-publication.test.ts, as gh, cosign, docker, helm and
# git: the name of the link that starts it selects the tool. $ARCHIVE holds the release's assets beside
# the remote state, one compact JSON file for each. Shell and not Node, since one publication starts
# these tools dozens of times.
# shellcheck disable=SC2016 # The single quotes hold jq programs.
set -eu

tool=${0##*/}

fail() {
	printf '%s\n' "$1" >&2
	exit 1
}

# Whether $1 is one of the other arguments.
has() {
	wanted=$1
	shift
	for argument; do
		if [ "$argument" = "$wanted" ]; then
			return 0
		fi
	done
	return 1
}

# The argument that follows the option $1.
option() {
	wanted=$1
	shift
	while [ "$#" -gt 1 ]; do
		if [ "$1" = "$wanted" ]; then
			printf '%s\n' "$2"
			return
		fi
		shift
	done
	fail "$tool needs $wanted"
}

# Reads the arguments of a signature or of its check: the options in $1 take one value each, the flags in $2
# none, and one argument is the subject. Refuses every other argument.
accept() {
	valued=" $1 "
	flags=" $2 "
	used=' '
	subject=
	shift 2
	while [ "$#" -gt 0 ]; do
		case $1 in
		-*)
			case $used in
			*" $1 "*) fail "$tool got $1 twice" ;;
			esac
			used="$used$1 "
			case $valued$flags in
			*" $1 "*) ;;
			*) fail "$tool does not expect $1 here" ;;
			esac
			case $valued in
			*" $1 "*)
				if [ "$#" -lt 2 ]; then
					fail "$tool needs a value for $1"
				fi
				shift
				;;
			esac
			;;
		'') fail "$tool got an empty argument" ;;
		*)
			if [ -n "$subject" ]; then
				fail "$tool got a second subject: $1"
			fi
			subject=$1
			;;
		esac
		shift
	done
	if [ -z "$subject" ]; then
		fail "$tool got no subject"
	fi
}

# The option $1 must have the value $2 in the other arguments.
expect() {
	name=$1
	expected=$2
	shift 2
	given=$(option "$name" "$@")
	if [ "$given" != "$expected" ]; then
		fail "$tool expects $name $expected, not $given"
	fi
}

# A cosign check must name the workflow $1 of this repository on main, and GitHub as the issuer.
signed_by() {
	workflow=$1
	shift
	expect --certificate-identity \
		"https://github.com/$GITHUB_REPOSITORY/.github/workflows/$workflow@refs/heads/main" "$@"
	expect --certificate-oidc-issuer https://token.actions.githubusercontent.com "$@"
}

# Rewrites the state file $1 with a jq program. The tests compare the exact bytes, so no newline ends it.
update() {
	file=$ARCHIVE/$1
	shift
	updated=$(jq -c "$@" "$file")
	printf '%s' "$updated" >"$file"
}

sha256() {
	if [ ! -f "$1" ]; then
		fail "open $1: no such file or directory"
	fi
	sum=$(sha256sum <"$1")
	printf '%s\n' "${sum%% *}"
}

last=
for last; do :; done

{
	printf '["%s"' "$tool"
	if [ "$#" -gt 0 ]; then
		printf ',"%s"' "$@"
	fi
	printf ']\n'
} >>"$CALL_LOG"

case $tool in
git)
	# The release commit has no owned source: grep finds nothing, and the tree lists no links.
	if has "$RELEASE_SHA" "$@"; then
		if [ "$1" = grep ]; then
			exit 1
		fi
		exit 0
	fi
	# The release before this one. Its tree links this checkout's tooling: the scenarios here are about
	# publication, and scripts/check-previous-verifier.test.ts owns the refusal.
	case "$1 ${2:-}" in
	"rev-parse "* | "worktree remove") ;;
	"worktree add")
		while [ "$#" -gt 2 ]; do
			shift
		done
		mkdir -p "$1"
		ln -s "$PWD/scripts" "$1/scripts"
		;;
	*) fail 'Unexpected git command' ;;
	esac
	;;
gh)
	case $1 in
	attestation)
		if [ "$2" != verify ]; then
			fail 'Unexpected gh command'
		fi
		shift 2
		workflows=$GITHUB_REPOSITORY/.github/workflows
		statement=https://in-toto.io/attestation/release/v0.1
		case $1 in
		oci://*)
			accept '--owner --signer-workflow --source-digest --predicate-type' \
				'--bundle-from-oci --deny-self-hosted-runners' "$@"
			expect --owner "${GITHUB_REPOSITORY%%/*}" "$@"
			expect --signer-workflow "$workflows/reusable-docker-build.yml" "$@"
			source=$(option --source-digest "$@")
			predicate=$(option --predicate-type "$@")
			if [ "$source" != "${NATIVE_SOURCE_COMMIT:-$RELEASE_SHA}" ]; then
				fail 'source digest does not match'
			fi
			if [ "${NATIVE_SELF_HOSTED:-}" = true ] && has --deny-self-hosted-runners "$@"; then
				fail 'self-hosted runner refused'
			fi
			if [ "$predicate" != "${NATIVE_PREDICATE:-https://slsa.dev/provenance/v1}" ]; then
				fail 'predicate type does not match'
			fi
			;;
		*.tgz)
			accept '--repo --signer-workflow --predicate-type' '' "$@"
			expect --repo "$GITHUB_REPOSITORY" "$@"
			expect --signer-workflow "$workflows/release.yml" "$@"
			expect --predicate-type "$statement" "$@"
			# The chart package has no release attestation in this scenario; images keep theirs.
			if [ "${CHART_ATTESTATION_MISSING:-}" = true ]; then
				fail 'no matching attestations found'
			fi
			;;
		*)
			# The lock, the k3s bundle and the extension package.
			accept '--bundle --repo --signer-workflow --predicate-type' '' "$@"
			expect --bundle "evidence/release-$TAG_NAME.intoto.jsonl" "$@"
			expect --repo "$GITHUB_REPOSITORY" "$@"
			expect --predicate-type "$statement" "$@"
			expect --signer-workflow "$workflows/release.yml" "$@"
			;;
		esac
		;;
	api)
		if [ "${AUTHORITY_UNAVAILABLE:-}" = true ]; then
			fail 'Release authority unavailable'
		fi
		endpoint=
		for argument; do
			case $argument in
			repos/*) endpoint=$argument ;;
			esac
		done
		projection=$(option --jq "$@")
		case $endpoint in
		*/commits/main) printf '%s\n' "${MAIN_SHA:-$RELEASE_SHA}" ;;
		*'/releases?per_page=100')
			if ! has --paginate "$@" || has --slurp "$@"; then
				fail 'Expected projected paginated release listing'
			fi
			# The release before every scenario's: published and immutable, so its verifier runs.
			jq -c '[{tag_name: "v0.92.0", draft: false, prerelease: false, immutable: true}] + .
				| map({target_commitish: "main"} + .) | '"$projection" "$ARCHIVE/releases"
			;;
		*/git/matching-refs/tags/*)
			if ! has --paginate "$@"; then
				fail 'Expected projected paginated tag listing'
			fi
			jq -c --arg prefix "${endpoint##*/git/matching-refs/tags/}" 'to_entries
				| map(select(.key | startswith($prefix)) | {ref: ("refs/tags/" + .key), object: .value})
				| '"$projection" "$ARCHIVE/tags"
			;;
		*/git/tags/*)
			jq -ce --arg sha "${endpoint##*/}" '.[$sha] // empty | '"$projection" "$ARCHIVE/tag-objects" ||
				fail 'gh: Not Found (HTTP 404)'
			;;
		*) fail 'Unexpected API endpoint' ;;
		esac
		;;
	release)
		if [ "$2" = view ] && [ "${RELEASE_UNAVAILABLE:-}" = true ]; then
			fail 'HTTP 502: Bad Gateway'
		fi
		state=$(cat "$ARCHIVE/state")
		case $2/$state in
		view/null | upload/null | edit/null) fail 'release not found' ;;
		esac
		case $2 in
		download)
			directory=$(option --dir "$@")
			set --
			for file in "$ARCHIVE"/*; do
				case ${file##*/} in
				state | aliases | releases | tags | tag-objects) ;;
				chart-registry | chart-metadata | chart-tags | chart-signatures) ;;
				*) set -- "$@" "$file" ;;
				esac
			done
			cp "$@" "$directory"
			;;
		view)
			if has --jq "$@"; then
				projection=$(option --jq "$@")
			else
				projection="{$(option --json "$@")}"
			fi
			jq -c "$projection" "$ARCHIVE/state"
			;;
		create)
			if [ "$state" != null ]; then
				fail 'a release with the same tag name already exists'
			fi
			target=$(option --target "$@")
			prerelease=false
			if has --prerelease "$@"; then
				prerelease=true
			fi
			printf '{"isDraft":true,"isImmutable":false,"isPrerelease":%s,"targetCommitish":"%s"}' \
				"$prerelease" "$target" >"$ARCHIVE/state"
			;;
		upload)
			case $state in
			*'"isDraft":true'*) ;;
			*) fail 'Immutable assets cannot be overwritten' ;;
			esac
			# The assets are the arguments between the tag and --clobber.
			shift 3
			assets=open
			for argument; do
				shift
				if [ "$argument" = --clobber ]; then
					assets=closed
				fi
				if [ "$assets" = open ]; then
					set -- "$@" "$argument"
				fi
			done
			cp "$@" "$ARCHIVE"
			;;
		edit)
			case $state in
			*'"isDraft":true'*) ;;
			*) fail 'Published releases cannot be edited' ;;
			esac
			prerelease=false
			if has --prerelease=true "$@"; then
				prerelease=true
			fi
			immutable=true
			if [ "${PUBLISH_MUTABLE:-}" = true ]; then
				immutable=false
			fi
			update state --argjson prerelease "$prerelease" --argjson immutable "$immutable" \
				'. + {isDraft: false, isPrerelease: $prerelease, isImmutable: $immutable}'
			# Publication creates a missing tag at the draft's target, as GitHub does.
			target=$(jq -r .targetCommitish "$ARCHIVE/state")
			update tags --arg tag "$3" --arg sha "$target" \
				'if has($tag) then . else . + {($tag): {type: "commit", sha: $sha}} end'
			;;
		*) fail 'Unexpected gh command' ;;
		esac
		;;
	*) fail 'Unexpected gh command' ;;
	esac
	;;
cosign)
	command=$1
	shift
	case $command in
	# A synthetic bundle is a JSON object naming the signed bytes, as keyless-sign.ts requires one.
	verify-blob)
		accept '--bundle --certificate-identity --certificate-oidc-issuer' '' "$@"
		signed_by release.yml "$@"
		bundle=$(option --bundle "$@")
		digest=$(sha256 "$subject")
		if ! grep -qF "\"sha256\":\"$digest\"" "$bundle"; then
			fail 'Signature mismatch'
		fi
		;;
	sign-blob)
		accept --bundle --yes "$@"
		bundle=$(option --bundle "$@")
		digest=$(sha256 "$subject")
		printf '{"sha256":"%s"}' "$digest" >"$bundle"
		;;
	verify-attestation)
		accept '--type --certificate-identity --certificate-oidc-issuer' '' "$@"
		expect --type spdxjson "$@"
		signed_by release.yml "$@"
		platform=$(jq -er --arg digest "${subject##*@}" \
			'first(.subjects[] | select(.digest == $digest)) | .platform' "$ARCHIVE/manifest.json")
		payload=$({
			printf '{"predicate":'
			cat "$ARCHIVE/server-linux-${platform#linux/}.spdx.json"
			printf '}'
		} | base64 | tr -d '\n')
		printf '{"payload":"%s"}\n' "$payload"
		;;
	sign)
		accept '' --yes "$@"
		# The registry keeps a signature beside the chart digest that the release signed.
		update chart-signatures --arg reference "$subject" '. + [$reference]'
		;;
	verify)
		accept '--certificate-identity --certificate-oidc-issuer --certificate-github-workflow-repository' \
			'' "$@"
		case $subject in
		*/charts/*)
			accept '--certificate-identity --certificate-oidc-issuer' '' "$@"
			signed_by release.yml "$@"
			# A chart digest verifies only with its registry signature; image signatures are not modelled.
			if ! grep -qF "\"$subject\"" "$ARCHIVE/chart-signatures"; then
				fail 'Error: no signatures found'
			fi
			;;
		*)
			signed_by reusable-docker-build.yml "$@"
			expect --certificate-github-workflow-repository "$GITHUB_REPOSITORY" "$@"
			;;
		esac
		;;
	*) fail 'Unexpected cosign command' ;;
	esac
	;;
helm)
	case "$1 $2" in
	"pull "*)
		# The registry holds chart packages by manifest reference; a pull by any other digest misses.
		reference=${2#oci://}
		if ! grep -qF "\"$reference\"" "$ARCHIVE/chart-registry"; then
			fail "Error: $reference: not found"
		fi
		directory=$(option --destination "$@")
		name=${reference##*/}
		jq -r --arg reference "$reference" '.[$reference].bytes' "$ARCHIVE/chart-registry" |
			base64 --decode >"$directory/${name%%:*}-${name#*:}.tgz"
		printf 'Digest: %s\n' "${reference#*@}"
		;;
	"show chart") cat "$ARCHIVE/chart-metadata" ;;
	"show values")
		# A package holds the values.yaml it was made from, after one line that names the package. Helm
		# prints its parse as JSON; this tree has no YAML parser, and the release lines are flat.
		awk '
			!/^  / { group = "" }
			$0 == "release:" || $0 == "images:" { group = substr($0, 1, length($0) - 1) }
			group != "" && /^  [^ ]+: ".*"$/ {
				colon = index($0, ": ")
				member = "\"" substr($0, 3, colon - 3) "\":" substr($0, colon + 2)
				members[group] = members[group] (members[group] == "" ? "" : ",") member
			}
			END { printf "{\"release\":{%s},\"images\":{%s}}\n", members["release"], members["images"] }
		' "$3"
		;;
	"registry login") cat >/dev/null ;;
	"package "*)
		directory=$(option --destination "$@")
		version=$(option --version "$@")
		application=$(option --app-version "$@")
		{
			printf 'packaged at %s\n' "$application"
			cat "$2/values.yaml"
		} >"$directory/hephaestus-$version.tgz"
		printf 'apiVersion: v2\nname: hephaestus\nversion: %s\nappVersion: %s\n' \
			"$version" "$application" >"$ARCHIVE/chart-metadata"
		;;
	"push "*)
		# A push writes the version tag; the registry answers with the manifest digest on stdout.
		digest=sha256:$(sha256 "$2")
		name=${3#oci://}/hephaestus
		version=${2##*/hephaestus-}
		version=${version%.tgz}
		bytes=$(base64 <"$2" | tr -d '\n')
		update chart-registry --arg reference "$name@$digest" --arg version "$version" --arg bytes "$bytes" \
			'. + {($reference): {version: $version, bytes: $bytes}}'
		update chart-tags --arg tag "$name:$version" --arg digest "$digest" '. + {($tag): $digest}'
		printf 'Pushed: %s\nDigest: %s\n' "$name:$version" "$digest"
		;;
	*) fail 'Unexpected helm command' ;;
	esac
	;;
docker)
	case "$1 $2 $3" in
	"buildx imagetools inspect")
		if has --raw "$@"; then
			# Every index holds every subject; the test writes the answer beside the tools.
			cat "${0%/*}/index.json"
			exit 0
		fi
		case $4 in
		*@*) digest=${4#*@} ;;
		*) digest=$(jq -r --arg tag "$4" '.[$tag] // ""' "$ARCHIVE/aliases") ;;
		esac
		# As `docker buildx imagetools inspect` answers for a tag that does not exist yet.
		if [ -z "$digest" ]; then
			fail "ERROR: $4: not found"
		fi
		printf '{"digest":"%s"}\n' "$digest"
		;;
	"buildx imagetools create")
		if ! grep -qF '"isImmutable":true' "$ARCHIVE/state"; then
			fail 'Aliases require immutable publication'
		fi
		while [ "$#" -gt 1 ]; do
			if [ "$1" = -t ]; then
				update aliases --arg tag "$2" --arg digest "${last##*@}" '. + {($tag): $digest}'
				if [ "${FAIL_PARTIAL:-}" = true ]; then
					exit 23
				fi
			fi
			shift
		done
		;;
	*) fail 'Unexpected docker command' ;;
	esac
	;;
*) fail 'Unexpected tool' ;;
esac
