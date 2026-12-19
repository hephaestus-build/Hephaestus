# Sourced by size-from-memory.sh, upgrade-cluster.sh and the restore Job of the chart. The image carries the server binaries of two
# PostgreSQL majors (ADR 0189). It runs the major of the cluster on the volume, so a new image never moves
# an existing cluster to another major. Only upgrade-cluster.sh does that, when the operator gives an upgrade
# mode in a stopped window. An empty volume gets the newest major.
#
# The volume records the active major in hephaestus-major. A cluster that an upgrade copied keeps the
# checkpoint of its source in hephaestus-upgraded-from, so that a copy older than its source never starts.
# A link upgrade renames the source's global/pg_control to pg_control.old. Before the new cluster is
# active, renaming it back gives the source back (pg_upgrade, "Reverting to old cluster"). After that,
# the source is part of the new cluster and never starts again. hephaestus-linked in the new cluster says
# that the two share their files, also after a restore brought the source's pg_control back.

postgres_root=/var/lib/postgresql
postgres_newest=19
postgres_previous=18
postgres_record=$postgres_root/hephaestus-major
postgres_docs=https://docs.hephaestus.build/admin/upgrade#upgrade-the-bundled-postgresql-to-19
postgres_volume_docs=https://docs.hephaestus.build/admin/upgrade#if-postgresql-refuses-the-volume

postgres_fail() {
	echo "postgresql: $1" >&2
	exit 1
}

postgres_data() { # major
	echo "$postgres_root/$1/docker"
}

# A restore can put the files of one major into the directory of the other.
postgres_has_cluster() { # major
	[ "$(cat "$(postgres_data "$1")/PG_VERSION" 2>/dev/null)" = "$1" ]
}

# pgBackRest writes pg_control last, so a restore that did not end leaves a cluster without it.
postgres_complete() { # major
	[ -e "$(postgres_data "$1")/global/pg_control" ]
}

# A cluster whose pg_control a link upgrade renamed.
postgres_linked() { # major
	[ -e "$(postgres_data "$1")/global/pg_control.old" ] && [ ! -e "$(postgres_data "$1")/global/pg_control" ]
}

# Part of a 19 cluster since a link upgrade that became active. The marker also covers a pg_control.old that someone
# renamed back: PostgreSQL 19 can have written to the files.
postgres_shared() {
	postgres_linked "$postgres_previous" || [ -e "$(postgres_data "$postgres_newest")/hephaestus-linked" ]
}

# Scripts read this text and compare it later, so it must not depend on the locale or the time zone.
postgres_controldata() { # major
	LC_ALL=C TZ=UTC "/usr/lib/postgresql/$1/bin/pg_controldata" -D "$(postgres_data "$1")"
}

# The identity, the state and the last checkpoint of a stopped cluster. A start changes the state at once, and the
# checkpoint only later.
postgres_checkpoint() { # major
	postgres_controldata "$1" |
		grep -E '^(Database system identifier|Database cluster state|Latest checkpoint location|Time of latest checkpoint):'
}

postgres_write_record() { # major
	# Without the sync, a loss of power after the rename can leave an empty record on some file systems. The restore
	# Job has no "set -e", so each step needs the one before it: a failed write must leave the old record.
	echo "$1" >"$postgres_record.tmp" && sync "$postgres_record.tmp" && mv "$postgres_record.tmp" "$postgres_record"
}

# Undoes an upgrade that did not become active. A link upgrade that stopped before its end leaves the
# source's pg_control renamed. No client used the new cluster, so the source's data files are unchanged.
postgres_undo_unfinished_upgrade() {
	staging=$postgres_root/$postgres_newest/upgrade
	[ -e "$staging" ] || return 0
	if postgres_linked "$postgres_previous" && ! postgres_has_cluster "$postgres_newest"; then
		mv "$(postgres_data "$postgres_previous")/global/pg_control.old" \
			"$(postgres_data "$postgres_previous")/global/pg_control"
		echo "postgresql: the unfinished link upgrade is undone, and PostgreSQL $postgres_previous is unchanged"
	fi
	# Only upgrade-cluster.sh writes here, and nothing in it is active.
	rm -rf "$staging"
}

postgres_active_major() {
	# A link upgrade commits with one rename and records it after that. A stop between the two leaves the 18 cluster
	# as part of the new one, whatever the record says.
	if postgres_linked "$postgres_previous" && postgres_has_cluster "$postgres_newest"; then
		echo "$postgres_newest"
		return 0
	fi
	active=$(cat "$postgres_record" 2>/dev/null || true)
	if [ -n "$active" ] && postgres_has_cluster "$active"; then
		echo "$active"
		return 0
	fi
	if [ -n "$active" ] && { postgres_has_cluster "$postgres_newest" || postgres_has_cluster "$postgres_previous"; }; then
		postgres_fail "the volume records PostgreSQL $active as active, but holds no cluster of it. Follow $postgres_volume_docs."
	fi
	if postgres_has_cluster "$postgres_newest" && postgres_has_cluster "$postgres_previous"; then
		postgres_fail "the volume holds a PostgreSQL $postgres_previous and a $postgres_newest cluster, but no record of the active one. Follow $postgres_volume_docs."
	fi
	if postgres_has_cluster "$postgres_newest"; then
		echo "$postgres_newest"
	elif postgres_has_cluster "$postgres_previous"; then
		echo "$postgres_previous"
	fi
}

# Selects the major to run and exports PG_MAJOR, PGDATA and PATH for the official entrypoint.
postgres_select_major() {
	requested=${HEPHAESTUS_POSTGRES_MAJOR:-}
	case $requested in
		'' | "$postgres_previous" | "$postgres_newest") ;;
		*) postgres_fail "PostgreSQL $requested is not supported. Select $postgres_previous or $postgres_newest." ;;
	esac
	postgres_undo_unfinished_upgrade
	active=$(postgres_active_major) || exit 1
	if [ -z "$active" ]; then
		for data in "$(postgres_data "$postgres_previous")" "$(postgres_data "$postgres_newest")"; do
			[ -z "$(ls -A "$data" 2>/dev/null)" ] ||
				postgres_fail "$data holds files but no complete cluster, such as after an interrupted restore. A new cluster would hide them. Follow $postgres_volume_docs."
		done
	fi
	# An empty volume gets the selected major, or the newest one, from the official entrypoint.
	major=${active:-${requested:-$postgres_newest}}
	# A value that stays behind after an upgrade or a return never changes the cluster that serves.
	if [ -n "$requested" ] && [ "$requested" != "$major" ]; then
		echo "postgresql: PostgreSQL $major keeps running. The selected major alone never moves a cluster ($postgres_docs)."
	fi
	if [ "$major" = "$postgres_newest" ] && [ -f "$(postgres_data "$major")/hephaestus-linked" ] &&
		[ -e "$(postgres_data "$postgres_previous")/global/pg_control" ]; then
		postgres_fail "a restore wrote a PostgreSQL $postgres_previous cluster into the files that it shares with the PostgreSQL $major cluster since a link upgrade. Neither starts. Move both aside, and restore again ($postgres_docs)."
	fi
	source_marker=$(postgres_data "$major")/hephaestus-upgraded-from
	if [ "$major" = "$postgres_newest" ] && [ -f "$source_marker" ] && postgres_has_cluster "$postgres_previous"; then
		if ! postgres_complete "$postgres_previous"; then
			# The restore that did not end already replaced what this cluster held, also if it ran after the copy.
			echo "postgresql: the PostgreSQL $postgres_previous cluster beside it is not complete, such as after a restore that did not end. It cannot start, and a return to it needs the final archive."
		elif [ "$(postgres_checkpoint "$postgres_previous")" != "$(cat "$source_marker")" ]; then
			postgres_fail "the PostgreSQL $major cluster is a copy of an older state of the PostgreSQL $postgres_previous cluster, which ran after the upgrade. Follow $postgres_volume_docs."
		fi
	fi
	[ "$(cat "$postgres_record" 2>/dev/null)" = "$major" ] || postgres_write_record "$major"
	PG_MAJOR=$major
	PGDATA=$(postgres_data "$major")
	PATH=/usr/lib/postgresql/$major/bin:$PATH
	# The archive command must name the directory that runs, not the major that the operator selected. pgBackRest
	# reads an environment variable before its configuration file.
	PGBACKREST_PG1_PATH=$PGDATA
	export PG_MAJOR PGDATA PATH PGBACKREST_PG1_PATH
	echo "postgresql: running PostgreSQL $major from $PGDATA"
}
