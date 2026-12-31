#!/bin/sh
# Keep the release Secret of Hephaestus: docs/admin/kubernetes.mdx § Create the Secret.
#
#   sh hephaestus-keys.sh [--namespace hephaestus] [--secret hephaestus-app] [--backups] [--metrics]
#                         [--external-database [--new-keys]]
#   sh hephaestus-keys.sh [--namespace …] [--secret …] --export-keys FILE
#   sh hephaestus-keys.sh [--namespace …] [--secret …] --check-keys FILE
#   sh hephaestus-keys.sh [--namespace …] [--secret …] --rotate KEY
#   sh hephaestus-keys.sh [--namespace …] [--secret …] --rename-keys
#   sh hephaestus-keys.sh [--namespace …] [--secret …] --remove-old-keys
#
# --export-keys writes the keys that a restore needs to a new file that only you can read, and
# --check-keys tells for each key whether that file still matches the Secret. Both change nothing.
# --rotate replaces a key and restarts the roles that read it: HEPHAESTUS_AUTH_STATE_COOKIE_KEY, or
# HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY or GITHUB_WEBHOOK_SECRET, which keep their previous value. The previous
# GITHUB_WEBHOOK_SECRET ends after seven days. After GITHUB_WEBHOOK_SECRET, set the new value at GitHub.
# --rename-keys copies each key with an old name to its new name and changes nothing else. A run without a
# mode does this too, before it adds a key. The old keys stay, because the previous release reads only them.
# --remove-old-keys removes them when the new release runs.
#
# It uses the current kubectl context. It creates the Secret, or adds only the keys that the Secret
# lacks. An explicitly supplied GitHub OAuth client secret replaces its stored value.
# It prints key names, never a value.
# k3s-install.sh runs it on every install; on another cluster, run it once before the first
# `helm upgrade --install`, also when Git holds the rest of the release.
#
# Values that it cannot generate come from the environment, and only when they are set:
#   GITHUB_OAUTH_CLIENT_SECRET          stored when it differs; seeds only a missing login provider.
#   DATABASE_OWNER_PASSWORD, DATABASE_APP_PASSWORD
#                                       the passwords of hephaestus_owner and hephaestus_app on your
#                                       PostgreSQL, with --external-database. New encryption keys for
#                                       that database need --new-keys.
set -eu

NAMESPACE=hephaestus
SECRET=hephaestus-app
BACKUPS=false
METRICS=false
EXTERNAL_DATABASE=false
NEW_KEYS=false
EXPORT=
CHECK=
ROTATE=
RENAME=
REMOVE=

die() {
	printf 'hephaestus-keys: %s\n' "$*" >&2
	exit 1
}
warn() { printf 'hephaestus-keys: warning: %s\n' "$*" >&2; }

while [ $# -gt 0 ]; do
	case $1 in
	--namespace) [ $# -ge 2 ] || die "--namespace needs a value"; NAMESPACE=$2; shift 2 ;;
	--secret) [ $# -ge 2 ] || die "--secret needs a value"; SECRET=$2; shift 2 ;;
	--backups) BACKUPS=true; shift ;;
	--metrics) METRICS=true; shift ;;
	--external-database) EXTERNAL_DATABASE=true; shift ;;
	--new-keys) NEW_KEYS=true; shift ;;
	--export-keys) [ $# -ge 2 ] && [ -n "$2" ] || die "--export-keys needs a file"; EXPORT=$2; shift 2 ;;
	--check-keys) [ $# -ge 2 ] && [ -n "$2" ] || die "--check-keys needs a file"; CHECK=$2; shift 2 ;;
	--rotate) [ $# -ge 2 ] && [ -n "$2" ] || die "--rotate needs a key name"; ROTATE=$2; shift 2 ;;
	--rename-keys) RENAME=true; shift ;;
	--remove-old-keys) REMOVE=true; shift ;;
	*) die "unknown argument: $1" ;;
	esac
done
modes=0
for mode in "$EXPORT" "$CHECK" "$ROTATE" "$RENAME" "$REMOVE"; do [ -z "$mode" ] || modes=$((modes + 1)); done
if [ "$modes" -gt 0 ] && { [ "$modes" -gt 1 ] || [ "$BACKUPS$METRICS$EXTERNAL_DATABASE$NEW_KEYS" != falsefalsefalsefalse ]; }; then
	die "--export-keys, --check-keys, --rotate, --rename-keys and --remove-old-keys each run alone, with at most --namespace and --secret"
fi
[ "$NEW_KEYS" = false ] || [ "$EXTERNAL_DATABASE" = true ] || die "--new-keys needs --external-database: for the bundled PostgreSQL, the script decides from its volume"
printf '%s\n' "$NAMESPACE" | grep -Eq '^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$' || die "not a namespace name: $NAMESPACE"
printf '%s\n' "$SECRET" | grep -Eq '^[a-z0-9]([-.a-z0-9]{0,251}[a-z0-9])?$' || die "not a Secret name: $SECRET"
for tool in kubectl openssl jq; do
	command -v "$tool" >/dev/null 2>&1 || die "$tool is not installed"
done

umask 077
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT
trap 'exit 1' HUP INT TERM
carriage=$(printf '\r')

# An error of the API stops the run here: it must never read as "no Secret", which would make new keys.
secret_json=$(kubectl -n "$NAMESPACE" get secret "$SECRET" -o json --ignore-not-found)
# jq on Windows ends each output line with CRLF, and $(...) strips only the LF, so every jq output
# that the script reads drops its CR.
existing=$(printf '%s' "$secret_json" | jq -r '.data // {} | keys[]' | tr -d '\r')
has() { printf '%s\n' "$existing" | grep -qx "$1"; }
# The keys that a restore needs: docs/admin/secret-custody.mdx § Keep the required keys outside the cluster.
RESTORE_KEYS='^(HEPHAESTUS_SECURITY_(CREDENTIAL_|PRIOR_CREDENTIAL_|PRIOR_)?ENCRYPTION_KEY|DATABASE_ADMIN_USERNAME|BACKUP_CIPHER_PASS)$'
value_of() { printf '%s' "$secret_json" | jq -r --arg key "$1" '.data[$key] // empty | @base64d' | tr -d '\r'; }

# The keys with a new name in this release, as OLD=NEW. The chart has the same list, and the server refuses to start
# when an old name has a value that its new name does not have.
RENAMED_KEYS='GH_APP_CLIENT_SECRET=GITHUB_APP_CLIENT_SECRET
GH_APP_PRIVATE_KEY=GITHUB_APP_PRIVATE_KEY
WEBHOOK_SECRET=GITHUB_WEBHOOK_SECRET
WEBHOOK_PREVIOUS_SECRET=GITHUB_WEBHOOK_SECRET_PREVIOUS
WEBHOOK_PREVIOUS_SECRET_UNTIL=GITHUB_WEBHOOK_SECRET_PREVIOUS_UNTIL
WEBHOOK_ROUTING_SECRET=HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY
WEBHOOK_ROUTING_PREVIOUS_SECRET=HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY_PREVIOUS
HEPHAESTUS_INTEGRATION_OAUTH_STATE_SECRET=HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY
GH_AUTH_TOKEN=GITHUB_CONTRIBUTORS_TOKEN
HEPHAESTUS_INTEGRATION_SLACK_CLIENT_SECRET=SLACK_CLIENT_SECRET
HEPHAESTUS_INTEGRATION_SLACK_SIGNING_SECRET=SLACK_SIGNING_SECRET
HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET=SLACK_SIGNING_SECRET_PREVIOUS
HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET_UNTIL=SLACK_SIGNING_SECRET_PREVIOUS_UNTIL'
# Each pair whose old key is there: "same OLD NEW", "copy OLD NEW" when the new key is absent or only the old one has a
# value, or "differs OLD NEW". An empty old key is copied too, so that no run makes a random value for its new name.
# The encoded values compare exactly, so a key with line breaks compares and copies as it is.
renamed=$(printf '%s' "$secret_json" | jq -r --arg pairs "$RENAMED_KEYS" '
	(.data // {}) as $data | $pairs | split("\n")[] | split("=") as [$old, $new] | select($data | has($old)) |
	($data[$new] // "") as $now |
	(if ($data | has($new) | not) then "copy" elif $data[$old] == $now then "same" elif $now == "" then "copy" else "differs" end) + " \($old) \($new)"' | tr -d '\r')
pairs() { printf '%s\n' "$renamed" | sed -n "s/^$1 //p"; }
# Neither value can be called the right one here, so the operator decides. Nothing changes before that.
refuse_differing() {
	[ -z "$(pairs differs)" ] || die "these keys of the Secret $NAMESPACE/$SECRET have different values under their old and new names, so nothing was changed:
$(pairs differs | sed 's/^\([^ ]*\) \(.*\)$/  \1 (old) and \2 (new)/')
Remove the key with the wrong value, and run this again: kubectl -n $NAMESPACE patch secret $SECRET --type=json -p '[{\"op\":\"remove\",\"path\":\"/data/KEY\"}]'"
}

if [ -n "$REMOVE" ]; then
	[ -n "$secret_json" ] || die "the Secret $NAMESPACE/$SECRET does not exist"
	refuse_differing
	[ -z "$(pairs copy)" ] || die "these keys of the Secret $NAMESPACE/$SECRET have only their old name, so nothing was changed: $(pairs copy | cut -d ' ' -f 1 | paste -sd ' ' -). Run --rename-keys first"
	if [ -z "$renamed" ]; then
		echo "The Secret $NAMESPACE/$SECRET has no key with an old name: nothing changed"
		exit 0
	fi
	# A server of the previous release cannot start again without the old keys.
	server=$(kubectl -n "$NAMESPACE" get deployment -l app.kubernetes.io/component=server -o json)
	[ "$(printf '%s' "$server" | jq '.items | length' | tr -d '\r')" = 1 ] ||
		die "the namespace $NAMESPACE needs exactly one server Deployment for --remove-old-keys, so nothing was changed"
	printf '%s' "$server" | jq -e '([.items[0].spec.template.spec.containers[].env[]?.name] | index("GITHUB_WEBHOOK_SECRET") != null)' >/dev/null ||
		die "the server of the namespace $NAMESPACE does not read the new names yet, so nothing was changed: upgrade the release first"
	# A rollout of no Pods counts as finished, and it proves nothing about the new release.
	printf '%s' "$server" | jq -e '.items[0].spec.replicas > 0' >/dev/null ||
		die "the server is stopped, so nothing was changed: remove the old keys when the new release runs"
	kubectl -n "$NAMESPACE" rollout status "$(printf '%s' "$server" | jq -r '"deployment/" + .items[0].metadata.name' | tr -d '\r')" --timeout=10s >/dev/null ||
		die "the server of the new release is not ready, so nothing was changed: remove the old keys when it runs"
	printf '%s' "$secret_json" | jq --arg old "$(pairs same | cut -d ' ' -f 1)" \
		'{metadata: {resourceVersion: .metadata.resourceVersion}, data: ($old | split("\n") | map({(.): null}) | add)}' >"$TEMP/secret-patch.json"
	kubectl -n "$NAMESPACE" patch secret "$SECRET" --type merge --patch-file "$TEMP/secret-patch.json" >/dev/null
	pairs same | sed 's/^\([^ ]*\) \(.*\)$/Removed \1, which is now \2/'
	echo "The previous release cannot run with this Secret any more."
	exit 0
fi

if [ -n "$EXPORT" ]; then
	[ -n "$secret_json" ] || die "the Secret $NAMESPACE/$SECRET does not exist: there is nothing to back up"
	{ has HEPHAESTUS_SECURITY_ENCRYPTION_KEY && has HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY; } ||
		die "the Secret $NAMESPACE/$SECRET lacks an encryption key: restore it before you back it up"
	# An empty key restores nothing, so a file that holds one is no backup.
	empty=$(printf '%s' "$secret_json" | jq -r --arg keys "$RESTORE_KEYS" \
		'[.data | to_entries[] | select(.key | test($keys)) | select(.value | @base64d == "") | .key] | join(" ")' | tr -d '\r')
	[ -z "$empty" ] || die "the Secret $NAMESPACE/$SECRET holds an empty $empty: restore it before you back it up"
	directory=$(cd "$(dirname "$EXPORT")" && pwd -P) || die "the folder of $EXPORT does not exist"
	case $directory in /var/lib/rancher | /var/lib/rancher/*) die "write the file outside the k3s data folder" ;; esac
	[ ! -e "$EXPORT" ] && [ ! -L "$EXPORT" ] || die "$EXPORT exists: name a new file, so that no older copy is overwritten"
	# A line break would split a value over two lines of the file, which then restores the wrong key.
	breaks=$(printf '%s' "$secret_json" | jq -r --arg keys "$RESTORE_KEYS" \
		'[.data | to_entries[] | select(.key | test($keys)) | .value | @base64d | select(test("[\r\n]"))] | length' | tr -d '\r')
	[ "$breaks" = 0 ] || die "a key of the Secret holds a line break, so a file cannot keep it: copy it with another tool"
	printf '%s' "$secret_json" | jq -r --arg keys "$RESTORE_KEYS" \
		'.data | to_entries[] | select(.key | test($keys)) | "\(.key)=\(.value | @base64d)"' | tr -d '\r' >"$TEMP/keys.env"
	[ -s "$TEMP/keys.env" ] || die "the Secret $NAMESPACE/$SECRET holds none of the keys that a restore needs"
	names=$(printf '%s' "$secret_json" | jq -r --arg keys "$RESTORE_KEYS" '[.data | keys[] | select(test($keys))] | join(" ")' | tr -d '\r')
	# umask 077 makes the new file 0600; noclobber refuses a file that appeared since the check above.
	(set -C && cat "$TEMP/keys.env" >"$EXPORT") || die "could not write $EXPORT"
	printf 'Wrote %s, readable only by you, with: %s\n' "$EXPORT" "$names"
	echo "Move it off this host, to a password manager or offline storage, and delete it here."
	exit 0
fi

if [ -n "$CHECK" ]; then
	[ -f "$CHECK" ] || die "no file: $CHECK"
	[ -n "$secret_json" ] || die "the Secret $NAMESPACE/$SECRET does not exist"
	status=0
	seen=
	while IFS= read -r line || [ -n "$line" ]; do
		line=${line%"$carriage"}
		case $line in '' | '#'*) continue ;; *=*) ;; *) die "$CHECK holds a line that is not KEY=VALUE" ;; esac
		key=${line%%=*}
		value=${line#*=}
		printf '%s\n' "$key" | grep -Eq '^[A-Z][A-Z0-9_]*$' || die "$CHECK holds a line that is not KEY=VALUE"
		seen="$seen $key"
		if ! has "$key"; then
			echo "$key: not in the Secret"
			status=1
		# The encoded values compare exactly: $(...) would drop a trailing line break from the Secret value.
		elif [ "$(printf '%s' "$secret_json" | jq -r --arg key "$key" '.data[$key]' | tr -d '\r')" = \
			"$(printf '%s' "$value" | openssl base64 -A | tr -d '\r\n')" ]; then
			echo "$key: matches"
		else
			echo "$key: differs from the Secret"
			status=1
		fi
	done <"$CHECK"
	[ -n "$seen" ] || die "$CHECK holds no key"
	for key in $existing; do
		printf '%s\n' "$key" | grep -Eq "$RESTORE_KEYS" || continue
		case " $seen " in *" $key "*) ;; *)
			echo "$key: not in the file"
			status=1
			;;
		esac
	done
	exit "$status"
fi

: >"$TEMP/secret.env"
added=
add() {
	# An empty value, for example from a failed openssl, would be kept by every later run.
	[ -n "$2" ] || die "no value for $1: nothing was changed"
	case $2 in *'
'* | *"$carriage"*) die "the value of $1 holds a line break" ;;
	esac
	printf '%s=%s\n' "$1" "$2" >>"$TEMP/secret.env"
	added="$added $1"
}
# A value from the environment, for a key that the Secret lacks.
supply() {
	value=$(printenv "$1" || true)
	[ -n "$value" ] || die "$2"
	add "$1" "$value"
}
# Random bytes as one line. openssl on Windows ends its line with CRLF, and $(...) strips only the LF.
# Without a pipe, the exit code of openssl counts, so a failure never leaves part of a value.
random() {
	line=$(openssl rand "$@") || return
	printf '%s' "${line%"$carriage"}"
}

if [ -n "$ROTATE" ]; then
	[ -n "$secret_json" ] || die "the Secret $NAMESPACE/$SECRET does not exist: there is nothing to rotate"
	case $ROTATE in
	HEPHAESTUS_AUTH_STATE_COOKIE_KEY)
		add HEPHAESTUS_AUTH_STATE_COOKIE_KEY "$(random -base64 32)"
		roles=server
		;;
	HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY | GITHUB_WEBHOOK_SECRET)
		# An old key would keep the value of before the rotation, and the server refuses two different values.
		[ -z "$renamed" ] || die "the Secret still has keys with old names, so nothing was changed: run --remove-old-keys when the new release runs, and then rotate"
		case $ROTATE in
		HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY) previous=HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY_PREVIOUS section="Retire the previous webhook signing key" ;;
		*) previous=GITHUB_WEBHOOK_SECRET_PREVIOUS section="Retire the previous webhook secret" ;;
		esac
		has "$ROTATE" || die "the Secret has no $ROTATE to rotate: run this without --rotate first"
		# The receiver accepts the current and one previous value. A second rotation would drop the
		# previous one, and every webhook that it signs would stop.
		! has "$previous" ||
			die "$previous is set, so a rotation would drop it and stop the webhooks that it signed: retire it first, as the $section section of Secret custody describes"
		add "$previous" "$(value_of "$ROTATE")"
		# The server refuses a previous webhook secret without an end time, or with one more than 14 days ahead.
		[ "$ROTATE" != GITHUB_WEBHOOK_SECRET ] ||
			add GITHUB_WEBHOOK_SECRET_PREVIOUS_UNTIL "$(jq -nr 'now + 7 * 86400 | floor | todate' | tr -d '\r')"
		add "$ROTATE" "$(random -hex 32)"
		# The server both signs webhooks and verifies their deliveries, so it reads both values at its start.
		roles=server
		;;
	*) die "--rotate takes HEPHAESTUS_AUTH_STATE_COOKIE_KEY, HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY or GITHUB_WEBHOOK_SECRET: the Rotate a value section of Secret custody gives the procedure for $ROTATE" ;;
	esac
	# A role reads the Secret only at its start, so each role must restart. Find each one before the
	# Secret changes: a selector that matches nothing restarts nothing and still succeeds.
	deployments=
	for role in $roles; do
		found=$(kubectl -n "$NAMESPACE" get deployment -l "app.kubernetes.io/component=$role" -o name)
		[ "$(printf '%s\n' "$found" | grep -c .)" = 1 ] ||
			die "the namespace $NAMESPACE needs exactly one $role Deployment for --rotate: nothing was changed"
		deployments="$deployments $found"
	done
	jq -Rn '[inputs | capture("^(?<key>[^=]+)=(?<value>.*)$")] | {stringData: (map({(.key): .value}) | add)}' \
		<"$TEMP/secret.env" >"$TEMP/secret-patch.json"
	kubectl -n "$NAMESPACE" patch secret "$SECRET" --type merge --patch-file "$TEMP/secret-patch.json" >/dev/null
	echo "Rotated $ROTATE"
	remaining=$deployments
	for deployment in $deployments; do
		kubectl -n "$NAMESPACE" rollout restart "$deployment" >/dev/null ||
			die "the Secret has the new value, but these did not restart:$remaining. Restart them with kubectl -n $NAMESPACE rollout restart, and do not run --rotate again"
		remaining=${remaining#" $deployment"}
		# A restart returns before the new pods run. Wait for them, so each restart ends with every pod on the new
		# values.
		kubectl -n "$NAMESPACE" rollout status "$deployment" --timeout=10m >/dev/null ||
			die "$deployment restarted, but it is not ready after 10 minutes. Check it with kubectl -n $NAMESPACE rollout status $deployment${remaining:+, then restart what did not restart yet:$remaining}. Do not run --rotate again"
		echo "Restarted $deployment"
	done
	[ "$ROTATE" != GITHUB_WEBHOOK_SECRET ] ||
		echo "Now set the new GITHUB_WEBHOOK_SECRET at GitHub within three days, as the Webhook secret section of Secret custody describes. The server refuses the previous one after seven days"
	exit 0
fi

# Before a missing key gets a random value: a new GITHUB_WEBHOOK_SECRET that GitHub does not have stops every webhook.
refuse_differing
copied=$(pairs copy)
existing=$(printf '%s\n' "$existing"; printf '%s\n' "$copied" | cut -d ' ' -f 2)
# Writes the copies and the added keys in one patch. The resourceVersion refuses it when the Secret has changed since.
write_secret() {
	{ [ -n "$copied" ] || [ -s "$TEMP/secret.env" ]; } || return 0
	jq -Rn '[inputs | capture("^(?<key>[^=]+)=(?<value>.*)$")] | map({(.key): .value}) | add // {}' \
		<"$TEMP/secret.env" >"$TEMP/added.json"
	printf '%s' "$secret_json" | jq --arg copied "$copied" --slurpfile added "$TEMP/added.json" '
		.data as $data | {
			metadata: {resourceVersion: .metadata.resourceVersion},
			data: ([$copied | split("\n")[] | select(. != "") | split(" ") as [$old, $new] | {($new): $data[$old]}] | add // {}),
			stringData: $added[0]
		}' >"$TEMP/secret-patch.json"
	kubectl -n "$NAMESPACE" patch secret "$SECRET" --type merge --patch-file "$TEMP/secret-patch.json" >/dev/null
	[ -z "$copied" ] || {
		printf '%s\n' "$copied" | sed 's/^\([^ ]*\) \(.*\)$/Copied \1 to \2/'
		echo "The old keys stay for the previous release. When the new release runs, remove them with --remove-old-keys"
	}
}
if [ -n "$RENAME" ]; then
	[ -n "$secret_json" ] || die "the Secret $NAMESPACE/$SECRET does not exist"
	write_secret
	[ -n "$copied" ] || echo "Every key of the Secret $NAMESPACE/$SECRET has its new name: nothing changed"
	exit 0
fi

if [ "$EXTERNAL_DATABASE" = false ]; then
	database=$(kubectl -n "$NAMESPACE" get pvc -l app.kubernetes.io/component=postgresql -o name)
	if [ -n "$database" ] && ! { has DATABASE_ADMIN_USERNAME && has DATABASE_ADMIN_PASSWORD &&
		has HEPHAESTUS_SECURITY_ENCRYPTION_KEY && has HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY; }; then
		die "the PostgreSQL volume exists, but the Secret $SECRET lacks its administrator login or an encryption key. A new value would lock the database or lose what it encrypts. Restore the Secret from your backup, and run this again"
	fi
	# The administrator of the bundled PostgreSQL. No Hephaestus process logs in with it.
	has DATABASE_ADMIN_USERNAME || add DATABASE_ADMIN_USERNAME postgres
	has DATABASE_ADMIN_PASSWORD || add DATABASE_ADMIN_PASSWORD "$(random -hex 24)"
	# The migration Job sets these passwords on the roles before each migration.
	has DATABASE_OWNER_PASSWORD || add DATABASE_OWNER_PASSWORD "$(random -hex 24)"
	has DATABASE_APP_PASSWORD || add DATABASE_APP_PASSWORD "$(random -hex 24)"
else
	has DATABASE_OWNER_PASSWORD || supply DATABASE_OWNER_PASSWORD "--external-database: set DATABASE_OWNER_PASSWORD to the password of hephaestus_owner on your PostgreSQL"
	has DATABASE_APP_PASSWORD || supply DATABASE_APP_PASSWORD "--external-database: set DATABASE_APP_PASSWORD to the password of hephaestus_app on your PostgreSQL"
	# This script cannot see whether your PostgreSQL holds data, so new keys need an explicit choice.
	if [ "$NEW_KEYS" = false ] && { ! has HEPHAESTUS_SECURITY_ENCRYPTION_KEY || ! has HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY; }; then
		die "the Secret $SECRET lacks an encryption key. If your PostgreSQL holds Hephaestus data, restore both keys from your backup: new keys cannot read that data. For a database without Hephaestus data, run this again with --new-keys"
	fi
fi
# "heph" and random hex, or nothing when openssl fails: a bare "heph" would pass the check in add.
heph_random() { suffix=$(random -hex 16) && [ -n "$suffix" ] && printf 'heph%s' "$suffix"; }
# Each key gets its own value (docs/admin/secret-custody.mdx § Generation and rotation).
has HEPHAESTUS_SECURITY_ENCRYPTION_KEY || add HEPHAESTUS_SECURITY_ENCRYPTION_KEY "$(random -hex 16)"
has HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY || add HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY "$(random -hex 16)"
has HEPHAESTUS_AUTH_STATE_COOKIE_KEY || add HEPHAESTUS_AUTH_STATE_COOKIE_KEY "$(random -base64 32)"
has HEPHAESTUS_RUNTIME_TOKEN || add HEPHAESTUS_RUNTIME_TOKEN "$(random -hex 32)"
# The operator supplies separate stores for workflow state and evidence.
for key in HEPHAESTUS_RUNTIME_MODEL_BINDINGS \
    HEPHAESTUS_RUNTIME_WORKERD_CLUSTER_BUCKET \
    HEPHAESTUS_RUNTIME_WORKERD_CLUSTER_KEY \
    HEPHAESTUS_RUNTIME_AWS_ENDPOINT_URL_S3 \
    HEPHAESTUS_RUNTIME_AWS_REGION \
    HEPHAESTUS_RUNTIME_AWS_ACCESS_KEY_ID \
    HEPHAESTUS_RUNTIME_AWS_SECRET_ACCESS_KEY \
    HEPHAESTUS_EVIDENCE_BUCKET \
    HEPHAESTUS_EVIDENCE_ENDPOINT \
    HEPHAESTUS_EVIDENCE_REGION \
    HEPHAESTUS_EVIDENCE_ACCESS_KEY \
    HEPHAESTUS_EVIDENCE_SECRET_KEY; do
 if ! has "$key"; then
  supply "$key" "Set $key for the private runtime and evidence store. See the Secret custody guide."
 fi
done
has GITHUB_WEBHOOK_SECRET || add GITHUB_WEBHOOK_SECRET "$(random -hex 32)"
has HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY || add HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY "$(random -hex 32)"
has HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY || add HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY "$(random -hex 32)"
if [ "$BACKUPS" = true ]; then
	has BACKUP_CIPHER_PASS || add BACKUP_CIPHER_PASS "$(random -base64 48)"
	has DATABASE_BACKUP_REPORTER_PASSWORD || add DATABASE_BACKUP_REPORTER_PASSWORD "$(random -hex 24)"
fi
# The login of hephaestus_monitor, for postgresql.metrics.enabled.
if [ "$METRICS" = true ]; then
	has DATABASE_MONITOR_PASSWORD || add DATABASE_MONITOR_PASSWORD "$(random -hex 24)"
fi

changed=
client_secret=$(printenv GITHUB_OAUTH_CLIENT_SECRET || true)
if [ -n "$client_secret" ]; then
	current=$(printf '%s' "$secret_json" | jq -r '.data.GITHUB_OAUTH_CLIENT_SECRET // empty | @base64d' | tr -d '\r')
	if [ "$current" != "$client_secret" ]; then
		add GITHUB_OAUTH_CLIENT_SECRET "$client_secret"
		# Existing login providers keep their database value. This supplies the startup seed for a missing login provider.
		[ -z "$secret_json" ] || changed=GITHUB_OAUTH_CLIENT_SECRET
	fi
elif ! has GITHUB_OAUTH_CLIENT_SECRET; then
	warn "the Secret has no GITHUB_OAUTH_CLIENT_SECRET: GitHub sign-in fails until you run this again with it set"
fi

if [ -z "$secret_json" ]; then
	kubectl -n "$NAMESPACE" create secret generic "$SECRET" --from-env-file="$TEMP/secret.env" >/dev/null
else
	write_secret
fi

for key in $added; do
	if [ "$key" = "$changed" ]; then
		echo "Changed $key"
	else
		echo "Added $key"
	fi
done
[ -n "$added$copied" ] || echo "The Secret $NAMESPACE/$SECRET has every key: nothing changed"

if [ -n "$changed" ]; then
	warn "GITHUB_OAUTH_CLIENT_SECRET changed in Kubernetes. A login provider that already exists keeps its database credential."
	warn "for an existing provider, use Instance administration / Login providers: https://docs.hephaestus.build/admin/secret-custody#login-provider-secrets"
fi
