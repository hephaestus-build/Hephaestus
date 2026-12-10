#!/bin/sh
# Sourced by size-from-memory.sh, as the postgres user, before the server opens its port. glibc sorts
# text, so an index that another glibc built can miss rows or admit a duplicate. For each database
# whose recorded collation version differs from this image's, a temporary server rebuilds the indexes
# and only then records the version. A failure ends the container, so no client reaches the data
# (docs/admin/upgrade.mdx). A marker in the data directory names the glibc of the last complete check,
# so that an ordinary start does not start a server twice. A restored backup brings the marker of its
# own glibc, or none.

collation_psql() { # database, psql arguments
	connect_to=$1
	shift
	PGOPTIONS='-c statement_timeout=0 -c lock_timeout=0' psql -X -q -At -w -v ON_ERROR_STOP=1 -v VERBOSITY=terse \
		-h "$collation_socket" -U "${POSTGRES_USER:-postgres}" -d "$connect_to" "$@"
}

stop_collation_server() {
	# SIGINT is PostgreSQL's fast shutdown: it ends a running REINDEX and leaves the data consistent.
	kill -INT "$collation_server" 2>/dev/null || true
	wait "$collation_server"
}

fail_collation() {
	echo "collation: $1. PostgreSQL does not open its port." >&2
	stop_collation_server || true
	exit 1
}

reindex_after_glibc_change() { # the postgres command line
	# A new data directory has nothing to rebuild: initdb records the version of this image.
	[ -s "$PGDATA/PG_VERSION" ] || return 0
	collation_marker=$PGDATA/hephaestus-glibc-version
	glibc=$(getconf GNU_LIBC_VERSION)
	if [ "$(cat "$collation_marker" 2>/dev/null)" = "$glibc" ]; then
		echo "collation: this data directory was already checked with $glibc"
		return 0
	fi

	started=$(date +%s)
	echo "collation: checking each database against $glibc before PostgreSQL opens its port"
	collation_socket=$(mktemp -d)
	# A postmaster that ran as PID 1 left a lock file that now names tini. PostgreSQL takes the lock of
	# its parent for stale, but the temporary server is tini's grandchild.
	if [ "$(head -n 1 "$PGDATA/postmaster.pid" 2>/dev/null)" = 1 ] && [ "$(cat /proc/1/comm)" = tini ]; then
		rm "$PGDATA/postmaster.pid"
	fi
	# No TCP address and a socket directory of its own: no client reaches this server. The other settings
	# stay, so it archives its WAL as the real server does. A failed index build names key values, which
	# can be personal data, in the DETAIL line that terse drops.
	"$@" -c listen_addresses= -c unix_socket_directories="$collation_socket" -c log_error_verbosity=terse &
	collation_server=$!
	trap 'stop_collation_server; exit 1' INT TERM

	# A restored data directory replays its WAL first, and REINDEX cannot run during recovery.
	until [ "$(collation_psql postgres -c 'SELECT pg_is_in_recovery()' 2>/dev/null)" = f ]; do
		kill -0 "$collation_server" 2>/dev/null || fail_collation "the temporary server stopped"
		sleep 1
	done

	collation_psql postgres -c 'SELECT datname FROM pg_database WHERE datallowconn
		AND datcollversion IS DISTINCT FROM pg_database_collation_actual_version(oid) ORDER BY datname' \
		>"$collation_socket/databases" || fail_collation "the databases could not be listed"
	rebuilt=0
	while IFS= read -r database <&3; do
		echo "collation: reindexing database $database"
		# In the background, so that a stop signal does not wait for the end of the REINDEX.
		collation_psql "$database" -c 'REINDEX DATABASE' </dev/null &
		wait $! || fail_collation "REINDEX failed in database $database, and the error above names the index"
		echo 'ALTER DATABASE :"database" REFRESH COLLATION VERSION;' |
			collation_psql "$database" -v database="$database" ||
			fail_collation "the collation version of database $database could not be recorded"
		rebuilt=$((rebuilt + 1))
	done 3<"$collation_socket/databases"

	stop_collation_server || fail_collation "the temporary server did not stop cleanly"
	trap - INT TERM
	rm -rf "$collation_socket"
	echo "$glibc" >"$collation_marker"
	echo "collation: reindexed $rebuilt databases in $(($(date +%s) - started)) s"
}

reindex_after_glibc_change "$@"
