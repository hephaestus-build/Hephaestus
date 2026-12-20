#!/bin/sh
# Upgrades the PostgreSQL 18 cluster on the volume to 19 with pg_upgrade, when the operator selected 19
# (HEPHAESTUS_POSTGRES_MAJOR) and an upgrade mode in an apply that stops every writer. The chart runs it as
# an init container of the PostgreSQL Pod only in such an apply, so the old server has stopped cleanly
# (ADR 0189, docs/admin/upgrade.mdx § Upgrade the bundled PostgreSQL to 19).
#
# HEPHAESTUS_POSTGRES_UPGRADE_MODE is copy, link or return. copy leaves the 18 cluster unchanged and needs free
# space about its size. link needs little space, but once 19 starts, the 18 cluster never starts again.
# return undoes an unfinished upgrade, or goes back to the 18 cluster of a copy, and the writes to 19 stay
# behind. The operator runs it on the volume, and the chart does not offer it: the chart would then start 18
# with this image, which rebuilds the indexes for its own glibc. The image of an earlier release can have
# another glibc, and must find the cluster as it left it.
# The new cluster is built in 19/upgrade and becomes 19/docker only after pg_upgrade succeeded, so a
# failure before that rename leaves 18 usable (postgres-major.sh undoes a link that did not finish).
# shellcheck disable=SC2154 # postgres-major.sh, sourced below, sets the postgres_* names.
set -eu

if [ "$(id -u)" = 0 ]; then
	exec gosu postgres "$0" "$@"
fi

# shellcheck disable=SC1091 # the file beside this one, at its path in the image
. /usr/local/bin/postgres-major.sh

requested=${HEPHAESTUS_POSTGRES_MAJOR:-}
mode=${HEPHAESTUS_POSTGRES_UPGRADE_MODE:-}
case $mode in
	copy) transfer=--copy-file-range ;;
	link) transfer=--link ;;
	return) transfer= ;;
	*) postgres_fail "the upgrade mode '$mode' is not copy, link or return" ;;
esac

postgres_undo_unfinished_upgrade
active=$(postgres_active_major) || exit 1
if [ "$mode" = return ]; then
	if [ "$requested" != "$postgres_previous" ]; then
		postgres_fail "a return goes to PostgreSQL $postgres_previous, not to ${requested:-an empty value}"
	fi
	if [ "$active" != "$postgres_newest" ]; then
		echo "postgresql-upgrade: nothing to return from (active ${active:-none})"
		exit 0
	fi
	if postgres_shared; then
		postgres_fail "the PostgreSQL $postgres_previous cluster became part of the PostgreSQL $postgres_newest cluster in a link upgrade, so it cannot start. Restore the final archive of the upgrade window ($postgres_docs)."
	fi
	if ! postgres_has_cluster "$postgres_previous"; then
		postgres_fail "the volume holds no PostgreSQL $postgres_previous cluster to return to. Restore the final archive of the upgrade window ($postgres_docs)."
	fi
	if ! postgres_complete "$postgres_previous"; then
		postgres_fail "the PostgreSQL $postgres_previous cluster is not complete, such as after a restore that did not end, so it cannot start. PostgreSQL $postgres_newest stays active. Restore the final archive of the upgrade window ($postgres_docs)."
	fi
	postgres_write_record "$postgres_previous"
	sync
	echo "postgresql-upgrade: returned to the PostgreSQL $postgres_previous cluster, as it was before the upgrade"
	exit 0
fi
if [ -z "$requested" ] || [ -z "$active" ] || [ "$requested" -le "$active" ]; then
	echo "postgresql-upgrade: nothing to upgrade (active ${active:-none}, selected ${requested:-none})"
	exit 0
fi
if [ "$active" != "$postgres_previous" ] || [ "$requested" != "$postgres_newest" ]; then
	postgres_fail "an upgrade from PostgreSQL $active to $requested is not supported"
fi

old=$(postgres_data "$postgres_previous")
new=$(postgres_data "$postgres_newest")
staging=$postgres_root/$postgres_newest/upgrade
old_bin=/usr/lib/postgresql/$postgres_previous/bin
new_bin=/usr/lib/postgresql/$postgres_newest/bin

if postgres_shared; then
	postgres_fail "the PostgreSQL $postgres_previous cluster is part of an earlier link upgrade and cannot be upgraded. Follow $postgres_docs."
fi
if ! postgres_complete "$postgres_previous"; then
	postgres_fail "the PostgreSQL $postgres_previous cluster is not complete, such as after a restore that did not end, so no release can start it. Repeat the restore, and upgrade again after that. Follow $postgres_volume_docs."
fi
# A clean stop archives the WAL first, but PostgreSQL gives up if the archive fails or takes too long. pg_upgrade and
# the recovery below run the old server without an archive, so PostgreSQL would recycle this WAL, and the archive would
# get a gap. An interrupted upgrade thus leaves no such file, and its next try continues.
set -- "$old"/pg_wal/archive_status/????????????????????????.ready
if [ -e "$1" ]; then
	postgres_fail "WAL files of the PostgreSQL $postgres_previous cluster still wait for the archive, and PostgreSQL $postgres_previous is unchanged. Start it with the release that ran it, repair the archive, stop it, and upgrade again. Follow $postgres_docs."
fi
cluster_state() {
	postgres_controldata "$postgres_previous" | sed -n 's/^Database cluster state: *//p'
}
# pg_upgrade runs the old server itself, so an upgrade that was killed, as by a restart of the node, leaves the cluster
# "in production", and so does a loss of power. Crash recovery needs only the WAL in the data directory. A restored
# backup has the same state, but it needs its archive and the operator's target, so only the release may start it.
state=$(cluster_state)
case $state in
	'in production' | 'in crash recovery' | 'shutting down')
		if [ ! -e "$old/backup_label" ] && [ ! -e "$old/recovery.signal" ] && [ ! -e "$old/standby.signal" ]; then
			echo "postgresql-upgrade: the PostgreSQL $postgres_previous cluster did not stop cleanly (state: $state). It starts once to recover, without a port and without its archive."
			# Single-user mode replays the WAL, stops cleanly at the end of its input, and opens no socket. pg_rewind
			# recovers the same way. pg_ctl can take the lock file of a server that was killed less than 2 s ago for the
			# new one, because a new container often gives both the same process ID. PostgreSQL itself accepts a lock
			# file with its own or its parent's ID as stale, so it must stay a direct child of this script.
			"$old_bin/postgres" --single -D "$old" -c archive_mode=off template1 </dev/null >/dev/null || true
			state=$(cluster_state)
		fi
		;;
esac
if [ "$state" != "shut down" ]; then
	postgres_fail "the PostgreSQL $postgres_previous cluster did not stop cleanly (state: $state). Start it once with the release that ran it, stop it, and upgrade again."
fi

# A 19 cluster beside the active 18 one is a copy from an earlier upgrade that 18 replaced, or one that stopped
# before the volume recorded it. The official entrypoint refuses to initialize a cluster beside another
# /var/lib/postgresql/*/docker, so it moves below that.
if [ -e "$new" ]; then
	mkdir -p "$postgres_root/superseded"
	superseded=$postgres_root/superseded/$postgres_newest-$(date -u +%Y%m%dT%H%M%SZ)
	mv "$postgres_root/$postgres_newest" "$superseded"
	echo "postgresql-upgrade: the PostgreSQL $postgres_newest cluster of an earlier upgrade is not active. It moved to $superseded, and nothing is deleted."
fi

# Free space after the upgrade must stay above 15 % of the file system. On one host, the images share it, and
# the kubelet evicts Pods below that (imagefs.available in deploy/platform/k3s-kubelet.yaml). Each mode writes, for
# each database, the new catalogs, the WAL of its schema and the dump of its schema and statistics. The size of the
# data does not matter for them. Very wide statistics can take more than the reserve of one database, so the rehearsal
# measures it. The three databases of initdb fit the reserve of the first one. A copy also needs the size of the old
# cluster without its WAL, and 10 % more. This does not count what PostgreSQL 19 writes after that, its WAL and the
# rebuild of the indexes: only a running server knows both sizes, so the check before the window reads them there
# (deploy/platform/hephaestus-postgres-upgrade-space.sh).
size_kib=$(du -sk --exclude=pg_wal "$old" | cut -f1)
# PostgreSQL gives the databases that an installation adds the identifiers from 16384. The count misses a database in a
# tablespace of its own, and includes the directory that a crashed CREATE DATABASE leaves.
databases=0
for directory in "$old"/base/*; do
	case ${directory##*/} in
		*[!0-9]*) ;;
		*) [ "${directory##*/}" -lt 16384 ] || databases=$((databases + 1)) ;;
	esac
done
[ "$databases" -gt 0 ] || databases=1
need_kib=$((databases * 256 * 1024))
if [ "$mode" = copy ]; then
	need_kib=$((need_kib + size_kib + size_kib / 10))
fi
space=$(df -Pk "$postgres_root" | awk 'NR == 2 { print $2, $4 }')
total_kib=${space% *}
available_kib=${space#* }
floor_kib=$((total_kib * 15 / 100))
if [ $((available_kib - need_kib)) -lt "$floor_kib" ]; then
	postgres_fail "the $mode upgrade needs $((need_kib / 1024)) MiB and must leave $((floor_kib / 1024)) MiB free, but only $((available_kib / 1024)) MiB are free. PostgreSQL $postgres_previous is unchanged. Free space, or follow $postgres_docs."
fi

# The volume records the major that runs, so a stop after the commit of a copy keeps 18 active.
postgres_write_record "$postgres_previous"
started=$(date +%s)
echo "postgresql-upgrade: upgrading PostgreSQL $postgres_previous to $postgres_newest in $mode mode, $((size_kib / 1024)) MiB of data"
# pg_upgrade writes its socket and its scripts into the working directory.
work=$(mktemp -d)
cd "$work"
free_kib() {
	df -Pk "$postgres_root" | awk 'NR == 2 { print $4 }'
}
# The least free space while the upgrade runs. At its end, it has already deleted its working files.
while free_kib && sleep 0.2; do :; done >"$work/free" &
sampler=$!
fail_upgrade() {
	status=$?
	trap - EXIT
	kill "$sampler" 2>/dev/null || true
	[ "$status" = 0 ] && return 0
	# The log stays on the volume; the staging directory does not.
	# Kubernetes tries again after each failure, so only the last log stays.
	logs=$postgres_root/upgrade-logs
	rm -rf "$logs"
	# A full disk must not stop the undo below.
	mkdir "$logs" || true
	cp -R "$staging/pg_upgrade_output.d/." "$logs/" 2>/dev/null || true
	postgres_undo_unfinished_upgrade
	echo "postgresql-upgrade: the upgrade failed, and PostgreSQL $postgres_previous is unchanged. The logs of pg_upgrade, if it ran, are in $logs. Follow $postgres_docs." >&2
	exit "$status"
}
trap fail_upgrade EXIT
mkdir -p "$postgres_root/$postgres_newest"
# The new cluster gets the settings that pg_upgrade requires to match: the bootstrap superuser and the data
# checksums. Encoding and locale come from the image's environment, as for the old cluster.
checksums=--data-checksums
if [ "$(postgres_controldata "$postgres_previous" | sed -n 's/^Data page checksum version: *//p')" = 0 ]; then
	checksums=--no-data-checksums
fi
"$new_bin/initdb" --pgdata="$staging" --username="${POSTGRES_USER:-postgres}" --auth-local=trust \
	--auth-host=scram-sha-256 "$checksums" >/dev/null
# pg_upgrade transfers none of these files. The official entrypoint wrote the first two for the old cluster.
# It keeps each recorded collation version, so the first start of the new cluster rebuilds the indexes when the
# glibc changed (reindex-after-glibc-change.sh).
cp "$old/pg_hba.conf" "$staging/pg_hba.conf"
cp "$old/postgresql.auto.conf" "$staging/postgresql.auto.conf"
sed -ri "s/^#?(listen_addresses)\s*=\s*\S+.*/\1 = '*'/" "$staging/postgresql.conf"

# nproc counts the CPUs of the node, not the limit of the container. Each job takes memory of its own.
jobs=$(nproc)
[ "$jobs" -le 4 ] || jobs=4

upgrade() {
	"$new_bin/pg_upgrade" --old-bindir="$old_bin" --new-bindir="$new_bin" --old-datadir="$old" \
		--new-datadir="$staging" --username="${POSTGRES_USER:-postgres}" --socketdir="$work" \
		--jobs="$jobs" "$@"
}
upgrade --check "$transfer"
upgrade "$transfer"

if [ "$mode" = copy ]; then
	postgres_checkpoint "$postgres_previous" >"$staging/hephaestus-upgraded-from"
else
	: >"$staging/hephaestus-linked"
fi
kill "$sampler" 2>/dev/null || true
# A rehearsal compares this with the reserve. The last line can be cut off, so the final value comes separately.
least_kib=$({ sed '$d' "$work/free"; free_kib; } | sort -n | head -n 1)
echo "postgresql-upgrade: the upgrade took up to $(((available_kib - least_kib + 1023) / 1024)) MiB of free space, and $((need_kib / 1024)) MiB were reserved"
rm -rf "$staging/pg_upgrade_output.d"
# The whole new cluster reaches the disk before the rename that commits it.
sync
mv "$staging" "$new"
trap - EXIT
# The commit. From here, PostgreSQL 19 is active, and after a link, PostgreSQL 18 never starts again. A stop before
# the record leaves 19 active after a link and 18 active after a copy (postgres_active_major).
postgres_write_record "$postgres_newest"
sync
echo "postgresql-upgrade: PostgreSQL $postgres_newest is active"

# pg_upgrade carries the optimizer statistics over. This adds the ones it could not carry, such as those of
# extended statistics objects, before any client connects.
"$new_bin/postgres" -D "$new" -c listen_addresses= -c unix_socket_directories="$work" &
server=$!
until "$new_bin/pg_isready" -q -h "$work"; do
	kill -0 "$server" 2>/dev/null || postgres_fail "PostgreSQL $postgres_newest did not start after the upgrade"
	sleep 1
done
# Autovacuum builds the missing statistics later, so a failure here does not fail the upgrade.
"$new_bin/vacuumdb" -h "$work" -U "${POSTGRES_USER:-postgres}" --all --analyze-in-stages --missing-stats-only \
	--jobs="$jobs" ||
	echo "postgresql-upgrade: the missing planner statistics were not built; autovacuum builds them" >&2
kill -INT "$server"
wait "$server"
echo "postgresql-upgrade: done in $(($(date +%s) - started)) s"
