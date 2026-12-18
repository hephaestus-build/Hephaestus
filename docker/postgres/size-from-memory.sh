#!/bin/sh
# The entrypoint of the image built by the Dockerfile beside this file. It preloads
# pg_stat_statements, compresses the full-page images in the write-ahead log with lz4 and, in a
# container with a memory limit, sizes PostgreSQL from that limit. After an image with another glibc it
# rebuilds the indexes (reindex-after-glibc-change.sh). Then it runs the official entrypoint
# (docs/admin/sizing.mdx).
#
# A streamed answer inserts many small index entries; the first change to a page after a checkpoint
# writes the whole page to the WAL. lz4 halves those images for a little CPU per image
# (docs/admin/kubernetes.mdx, External PostgreSQL). First, postgres-major.sh selects the PostgreSQL major of
# the cluster on the volume.
#
# shared_buffers is 25 % of the limit, the starting value that the PostgreSQL manual (Resource
# consumption) gives; the manual also says that a larger shared_buffers needs a larger max_wal_size.
# max_connections leaves each connection about 16 MB, so the pools of the old and the new roles fit
# during a rolling update (docs/admin/sizing.mdx).
# Without a limit, PostgreSQL keeps its defaults: the host's memory is not PostgreSQL's to take. These
# flags come before the ones the container is started with, so a flag in a Compose `command` wins.
#
# The log settings record a lock wait longer than deadlock_timeout, a temporary file of 10 MB or more
# and an autovacuum or autoanalyze of a second or more. log_checkpoints is already on. The server log
# ranks LOG above ERROR, so at the default log_min_error_statement each of these lines would also quote
# its statement, literal values included. PANIC keeps every statement out of the log, also from ERROR
# lines: statement text is personal data (docs/admin/observability.mdx, Reading log records).
set -eu

case "${1:-}" in
	-*) set -- postgres "$@" ;;
esac

if [ "${1:-}" = postgres ]; then
	shift
	case "${1:-}" in
		--version | -V | --help | '-?') exec docker-entrypoint.sh postgres "$@" ;;
	esac
	# shellcheck disable=SC1091 # the file beside this one, at its path in the image
	. /usr/local/bin/postgres-major.sh
	postgres_select_major
	# cgroup v2, then v1. v1 reports a near-2^63 value for no limit, which the total below catches.
	limit=$(cat /sys/fs/cgroup/memory.max 2>/dev/null || cat /sys/fs/cgroup/memory/memory.limit_in_bytes 2>/dev/null || echo max)
	# awk prints a large product in exponent notation, so it reads kB and the shell multiplies.
	total=$(($(awk '/^MemTotal:/ { print $2 }' /proc/meminfo) * 1024))
	sizing=""
	case "$limit" in
		'' | *[!0-9]*) ;;
		*)
			if [ "$limit" -lt "$total" ]; then
				mb=$((limit / 1048576))
				maintenance=$((mb / 16))
				maintenance=$((maintenance < 64 ? 64 : maintenance > 1024 ? 1024 : maintenance))
				wal=$((mb / 2 < 1024 ? 1024 : mb / 2))
				connections=$((mb / 16))
				connections=$((connections < 100 ? 100 : connections > 400 ? 400 : connections))
				sizing="-c shared_buffers=$((mb / 4))MB -c effective_cache_size=$((mb * 3 / 4))MB"
				sizing="$sizing -c maintenance_work_mem=${maintenance}MB -c max_wal_size=${wal}MB"
				sizing="$sizing -c max_connections=$connections"
			fi
			;;
	esac
	logging="-c log_lock_waits=on -c log_temp_files=10MB -c log_autovacuum_min_duration=1s -c log_min_error_statement=panic"
	# From PostgreSQL 19, log_autovacuum_min_duration no longer covers autoanalyze. PostgreSQL 18 refuses the new name.
	if [ "$PG_MAJOR" -ge 19 ]; then
		logging="$logging -c log_autoanalyze_min_duration=1s"
	fi
	# shellcheck disable=SC2086 # $logging and $sizing hold only flags and numbers, so word splitting is safe.
	set -- postgres -c shared_preload_libraries=pg_stat_statements -c wal_compression=lz4 $logging $sizing "$@"
	# Before the port opens: an image with another glibc rebuilds the indexes of an existing data directory.
	if [ "$(id -u)" = 0 ]; then
		gosu postgres sh -c '. /usr/local/bin/reindex-after-glibc-change.sh' sh "$@" &
		reindex=$!
		# tini signals only this shell. A background command ignores INT, so the child gets TERM.
		trap 'kill -TERM "$reindex" 2>/dev/null; wait "$reindex"; exit 1' INT TERM
		wait "$reindex"
		trap - INT TERM
	else
		# shellcheck disable=SC1091 # the file beside this one, at its path in the image
		. /usr/local/bin/reindex-after-glibc-change.sh
	fi
fi

exec docker-entrypoint.sh "$@"
