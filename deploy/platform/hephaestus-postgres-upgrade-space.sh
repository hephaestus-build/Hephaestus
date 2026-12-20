#!/bin/sh
# Tells, before anything stops, whether the upgrade of the bundled PostgreSQL 18 to 19 fits the disk with its way
# back: docs/admin/upgrade.mdx § Check the free space. It changes nothing.
#
#   sh hephaestus-postgres-upgrade-space.sh --pending-mib N [--namespace hephaestus] [--release hephaestus]
#     [--mode link|copy] [--dump-percent 100] [--sizes "N N N N N N N N N"]
#
# It reads the live sizes from the running PostgreSQL 18 Pod, and counts the final archive on the same file
# system as the volume, as on one host. The options are sizes that only a measurement gives:
#
# --dump-percent  the final archive in percent of the database without its indexes, as a rehearsal measured it.
#                 100 is the safe value without a measurement. 0 is for an archive that exists already.
# --pending-mib   required. Everything else that the window still writes: the unpacked images that the host has not
#                 pulled yet, and the growth of the database in the migration of the release.
# --sizes         eight sizes in KiB and a count that you read yourself, instead of from the Pod: the file system,
#                 its free space, the 18 cluster without pg_wal, the Hephaestus database without its indexes, the indexes of
#                 all databases, the largest index, max_wal_size, and with a WAL archive the indexes of all databases
#                 again, otherwise 0. The count is the number of databases without postgres, template0 and
#                 template1, and at least 1. The script then cannot see a database that pg_upgrade refuses.
#
# It exits 0 when the way back fits without the deletion of the old clusters, 1 when it does not or when pg_upgrade
# would refuse the cluster, and 2 when it cannot tell.
set -eu

NAMESPACE=hephaestus
RELEASE=hephaestus
MODE="link"
DUMP_PERCENT=100
PENDING_MIB=
SIZES=
# What upgrade-cluster.sh reserves in each mode for each database: its new catalogs, the WAL of its schema, and the
# dump of its schema and statistics. scripts/postgres-major-upgrade-test.ts measures both modes against the reserve.
DATABASE_MIB=256
# On one host, the images share the file system, and the kubelet evicts Pods below this share of free space
# (imagefs.available in k3s-kubelet.yaml).
FLOOR_PERCENT=15

cannot() {
	echo "hephaestus-postgres-upgrade-space: $1" >&2
	exit 2
}

while [ $# -gt 0 ]; do
	[ $# -ge 2 ] || cannot "$1 needs a value"
	case $1 in
		--namespace) NAMESPACE=$2 ;;
		--release) RELEASE=$2 ;;
		--mode) MODE=$2 ;;
		--dump-percent) DUMP_PERCENT=$2 ;;
		--pending-mib) PENDING_MIB=$2 ;;
		--sizes)
			[ -n "$2" ] || cannot "--sizes needs eight sizes in KiB and the number of databases"
			SIZES=$2
			;;
		*) cannot "unknown option $1" ;;
	esac
	shift 2
done
# The shell reads a leading zero as octal, and a product above 2^63 wraps.
whole() { # number, most digits
	case $1 in
		'' | *[!0-9]* | 0?*) return 1 ;;
	esac
	[ ${#1} -le "$2" ]
}
[ -n "$PENDING_MIB" ] || cannot "--pending-mib is required. Give 0 only if every image is pulled and nothing migrates."
for number in "$DUMP_PERCENT" "$PENDING_MIB"; do
	whole "$number" 6 || cannot "--dump-percent and --pending-mib take whole numbers without a leading zero"
done
case $MODE in
	link | copy) ;;
	*) cannot "--mode is link or copy" ;;
esac

read_sizes() {
	pod=$(kubectl --namespace "$NAMESPACE" get pods --field-selector=status.phase=Running \
		-l "app.kubernetes.io/instance=$RELEASE,app.kubernetes.io/component=postgresql" -o name) ||
		cannot "kubectl cannot list the Pods of $NAMESPACE"
	case $pod in
		'' | *"
"*) cannot "found no single running PostgreSQL Pod of release $RELEASE in $NAMESPACE" ;;
	esac

	# The expansions belong to the shell in the Pod. Sizes are in KiB.
	# shellcheck disable=SC2016
	sizes=$(kubectl --namespace "$NAMESPACE" exec "$pod" -c postgresql -- sh -c '
		set -eu
		data=/var/lib/postgresql/18/docker
		test -s "$data/PG_VERSION"
		df -Pk /var/lib/postgresql | awk "NR == 2 { print \$2, \$4 }"
		du -sk --exclude=pg_wal "$data" | cut -f1
		query() {
			PGDATABASE=$1 psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -At -F " " -c "$2" </dev/null
		}
		query "$POSTGRES_DB" "
			SELECT (pg_database_size(current_database()) - coalesce(sum(pg_relation_size(indexrelid)), 0)::bigint) / 1024
			FROM pg_index"
		settings=$(query "$POSTGRES_DB" "
			SELECT pg_size_bytes(current_setting(\$\$max_wal_size\$\$)) / 1024,
				current_setting(\$\$archive_mode\$\$) <> \$\$off\$\$,
				(SELECT greatest(count(*), 1) FROM pg_database WHERE oid >= 16384)")
		databases=$(query "$POSTGRES_DB" "SELECT datname FROM pg_database WHERE datallowconn")
		# The rebuild of the first start covers each of these databases. An unread one gives no number.
		printf "%s\n" "$databases" | while IFS= read -r database; do
			query "$database" "
				SELECT coalesce(sum(pg_relation_size(indexrelid)), 0)::bigint / 1024,
					coalesce(max(pg_relation_size(indexrelid)), 0) / 1024
				FROM pg_index" || echo unread
		done | awk -v settings="$settings" "
			/unread/ { unread = 1 }
			{ indexes += \$1; if (\$2 + 0 > largest) largest = \$2 }
			END {
				if (unread) { print \"unread\"; exit }
				split(settings, setting, \" \")
				printf \"%d %d %d %d %d\\n\", indexes, largest, setting[1], (setting[2] == \"t\" ? indexes : 0), setting[3]
			}"
	') || cannot "cannot read the sizes from $pod. It must run PostgreSQL 18."
	# pg_upgrade --check refuses a database without connections, such as one that an earlier restore retained. Opened
	# again, a retained database would add an index rebuild that the sizes above do not count.
	# shellcheck disable=SC2016
	closed=$(kubectl --namespace "$NAMESPACE" exec "$pod" -c postgresql -- sh -c '
		psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At -c "
			SELECT datname FROM pg_database
			WHERE datname <> \$\$template0\$\$ AND (NOT datallowconn OR datconnlimit = -2
				OR datname ~ \$\$^heph_(failed|partial)_\$\$) ORDER BY datname"
	') || cannot "cannot list the databases of $pod"
	if [ -n "$closed" ]; then
		echo "NO-GO: pg_upgrade refuses a database that allows no connections, and a retained database takes uncounted space:"
		echo "$closed"
		exit 1
	fi
}

sizes=$SIZES
[ -n "$sizes" ] || read_sizes
# shellcheck disable=SC2086 # nine numbers, split into the positional parameters
set -- $sizes
[ $# -eq 9 ] || cannot "expected eight sizes in KiB and the number of databases, not: $sizes"
for size in "$@"; do
	whole "$size" 12 || cannot "expected eight sizes in KiB and the number of databases, not: $sizes"
done
total=$1 free=$2 cluster=$3 tables=$4 indexes=$5 largest=$6 wal=$7 archived=$8 databases=$9
if [ "$total" = 0 ] || [ "$free" -gt "$total" ] || [ "$cluster" = 0 ] || [ "$tables" = 0 ] ||
	[ "$indexes" -lt "$largest" ] || [ "$wal" = 0 ] || [ "$databases" = 0 ]; then
	cannot "these sizes do not belong to one running cluster: $sizes"
fi

dump=$((tables * DUMP_PERCENT / 100))
pending=$((PENDING_MIB * 1024))
floor=$((total * FLOOR_PERCENT / 100))
# An index build sorts into temporary files of about the size of the index, counted with 10 % more.
sort=$((largest + largest / 10))
upgrade=$((databases * DATABASE_MIB * 1024))
if [ "$MODE" = link ]; then
	# The way back of a link is a restore into a new cluster. Its sort files are the larger moment.
	cluster_back=$cluster
	sort_forward=0
	sort_back=$sort
	wal_back=$wal
else
	# The 18 cluster of a copy stays, so its way back needs no space.
	upgrade=$((upgrade + cluster + cluster / 10))
	cluster_back=0
	sort_forward=$sort
	sort_back=0
	wal_back=0
fi
# The first start of PostgreSQL 19 rebuilds every index when the glibc of the image changes. After a link, the 18
# cluster keeps the old index files. After a copy, the rebuild of a table needs its indexes twice. The archive
# accepts WAL of 19 only when the rebuild has ended and the stanza is upgraded, so the WAL of the rebuild stays.
forward=$((free - pending - dump - upgrade - indexes - sort_forward - wal - archived))
back=$((forward - cluster_back - sort_back - wal_back))

row() { # KiB, text
	awk -v kib="$1" -v text="$2" 'BEGIN { printf "%9.2f GiB  %s\n", kib / 1048576, text }'
}
row "$tables" "the database without its indexes, the base of --dump-percent"
echo
row "$free" "free now"
row "-$pending" "images and migration growth (--pending-mib)"
row "-$dump" "final archive (--dump-percent $DUMP_PERCENT)"
row "-$upgrade" "$MODE upgrade (databases: $databases)"
row "-$indexes" "index rebuild at the first start of PostgreSQL 19"
row "-$sort_forward" "temporary files of its largest index, plus 10 %"
row "-$wal" "WAL of PostgreSQL 19 (max_wal_size)"
row "-$archived" "WAL of the index rebuild, which waits for the archive"
row "$forward" "left after the upgrade"
row "-$cluster_back" "way back: new PostgreSQL 18 cluster without its WAL"
row "-$sort_back" "way back: temporary files of its largest index, plus 10 %"
row "-$wal_back" "way back: WAL of that cluster"
row "$back" "left after the way back, with the old clusters kept"
row "$floor" "floor: $FLOOR_PERCENT % of the file system"

if [ "$back" -ge "$floor" ]; then
	row "$((back - floor))" "margin"
	echo "GO: the upgrade and its way back fit."
	exit 0
fi
row "$((floor - back))" "missing"
if [ "$forward" -ge "$floor" ]; then
	echo "NO-GO: the upgrade fits, but its way back does not. Free the missing space before you stop anything."
else
	echo "NO-GO: the upgrade does not fit. Free the missing space before you stop anything."
fi
exit 1
