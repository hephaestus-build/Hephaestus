#!/bin/sh
# Sourced by size-from-memory.sh, as the postgres user, before the server opens its port. glibc sorts
# text, so an index that another glibc built can miss rows or admit a duplicate. A temporary server
# rebuilds the indexes of each database that records another collation version, for its default or for
# a named collation, and only then records the new versions. A failure ends the container, so no client
# reaches the data (docs/admin/upgrade.mdx). A marker in the data directory names the glibc of the last
# complete check, so that an ordinary start does not start a server twice. A restored backup brings the
# marker of its own glibc, or none.

# The named collations of this database whose recorded version differs. The default collation records
# its version on the database.
changed_collations="pg_collation c WHERE c.collversion IS DISTINCT FROM pg_collation_actual_version(c.oid)
	AND c.collprovider <> 'd' AND c.collencoding IN (-1, pg_char_to_encoding(getdatabaseencoding()))"

collation_psql() { # database, psql arguments
	connect_to=$1
	shift
	# The database comes from the environment: -d would read a name that holds "=" as a connection string.
	PGDATABASE=$connect_to PGOPTIONS='-c statement_timeout=0 -c lock_timeout=0 -c transaction_timeout=0
		-c default_transaction_read_only=off -c client_min_messages=warning' \
		psql -X -q -At -w -v ON_ERROR_STOP=1 -v VERBOSITY=terse \
		-h "$collation_socket" -p 5432 -U "${POSTGRES_USER:-postgres}" "$@"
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

# Writes the databases that need a rebuild to $collation_socket/stale.
find_stale_databases() {
	collation_psql template1 -c 'SELECT datname FROM pg_database WHERE datallowconn ORDER BY datname' \
		>"$collation_socket/databases" || fail_collation "the databases could not be listed"
	: >"$collation_socket/stale"
	while IFS= read -r database <&3; do
		stale=$(collation_psql "$database" -c "SELECT EXISTS (SELECT FROM $changed_collations) OR EXISTS (
			SELECT FROM pg_database WHERE datname = current_database()
			AND datcollversion IS DISTINCT FROM pg_database_collation_actual_version(oid))") ||
			fail_collation "database $database could not be checked"
		[ "$stale" = f ] || printf '%s\n' "$database" >>"$collation_socket/stale"
	done 3<"$collation_socket/databases"
}

# A restored data directory replays its WAL first, and REINDEX cannot run during recovery. With
# "paused-ends", a pause also ends the wait; otherwise a pause fails the check.
wait_for_end_of_recovery() {
	while :; do
		recovery=$(collation_psql template1 -c "SELECT CASE WHEN pg_is_in_recovery()
			THEN pg_get_wal_replay_pause_state() ELSE 'ended' END") || fail_collation "recovery could not be followed"
		case $recovery in
			ended) return ;;
			paused)
				[ "${1-}" = paused-ends ] && return
				fail_collation "recovery is paused, so restore with recovery_target_action=promote"
				;;
		esac
		sleep 1
	done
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
	# Only the postgres user can enter this directory, so its server needs no password.
	collation_socket=$(mktemp -d)
	echo 'local all all trust' >"$collation_socket/pg_hba.conf"
	# A postmaster that ran as PID 1 left a lock file that now names tini. PostgreSQL takes the lock of
	# its parent for stale, but the temporary server is tini's grandchild.
	if [ "$(head -n 1 "$PGDATA/postmaster.pid" 2>/dev/null)" = 1 ] && [ "$(cat /proc/1/comm)" = tini ]; then
		rm "$PGDATA/postmaster.pid"
	fi
	# Read before the start: the end of an archive recovery removes recovery.signal.
	archive_recovery=false
	if [ -f "$PGDATA/recovery.signal" ] && [ ! -f "$PGDATA/standby.signal" ]; then
		archive_recovery=true
	fi
	# No TCP address and a socket directory of its own: no client reaches this server. The other settings
	# stay, so it archives its WAL as the real server does. A failed index build names key values, which
	# can be personal data, in the DETAIL line that terse drops.
	"$@" -c listen_addresses= -c port=5432 -c unix_socket_directories="$collation_socket" \
		-c hba_file="$collation_socket/pg_hba.conf" -c log_error_verbosity=terse &
	collation_server=$!
	trap 'stop_collation_server; exit 1' INT TERM

	until pg_isready -q -h "$collation_socket" -p 5432; do
		kill -0 "$collation_server" 2>/dev/null || fail_collation "the temporary server stopped"
		sleep 1
	done

	# A server in recovery already answers queries, so a paused or standby server with nothing to
	# rebuild opens without waiting for the end. A restore with nothing to rebuild still waits for the
	# end of its recovery, or its pause: the end removes recovery.signal before it promotes the server,
	# and a stop between the two leaves data whose next start replays all the restored WAL, past the target.
	find_stale_databases
	if [ -s "$collation_socket/stale" ]; then
		wait_for_end_of_recovery
		find_stale_databases
	elif [ "$archive_recovery" = true ]; then
		wait_for_end_of_recovery paused-ends
	fi

	rebuilt=0
	while IFS= read -r database <&3; do
		echo "collation: reindexing database $database"
		# In the background, so that a stop signal does not wait for the end of the REINDEX.
		collation_psql "$database" -c 'REINDEX DATABASE' </dev/null &
		wait $! || fail_collation "REINDEX failed in database $database, and the error above says why"
		collation_psql "$database" -v database="$database" <<-SQL || fail_collation "the collation versions of database $database could not be recorded"
			SELECT format('ALTER COLLATION %s REFRESH VERSION', c.oid::regcollation) FROM $changed_collations \gexec
			ALTER DATABASE :"database" REFRESH COLLATION VERSION;
		SQL
		rebuilt=$((rebuilt + 1))
	done 3<"$collation_socket/stale"

	# A database that refuses connections is no one's live data, such as the copy that a restore keeps.
	collation_psql template1 -c "SELECT format('collation: database %s does not accept connections, so it was not checked', datname)
		FROM pg_database WHERE NOT datallowconn AND datname <> 'template0'" || fail_collation "the databases could not be listed"

	stop_collation_server || fail_collation "the temporary server did not stop cleanly"
	trap - INT TERM
	rm -rf "$collation_socket"
	echo "$glibc" >"$collation_marker"
	echo "collation: reindexed $rebuilt databases in $(($(date +%s) - started)) s"
}

reindex_after_glibc_change "$@"
