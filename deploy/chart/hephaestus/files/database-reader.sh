# Sets up the read-only login for diagnosis (docs/admin/monitoring.mdx § Give read access for diagnosis). Run it as
# the PostgreSQL administrator, with the password in the environment. Give it the last day of access, in UTC, and then
# the connection options of psql:
#
#   DATABASE_READER_PASSWORD=… sh database-reader.sh 2026-12-31 "host=… dbname=hephaestus user=…"
#
# It sends PostgreSQL only the SCRAM verifier of the password, which scram-sha-256.pl computes, and runs the quiet
# settings and the reader role in one psql session. No Job of the chart runs it: an operator runs it when a diagnosis
# needs it, and each run sets a new password and a new last day.
set -eu
here=$(dirname "$0")
if [ "$#" -lt 1 ]; then
    echo "database-reader.sh: give the last day of access first, such as 2026-12-31" >&2
    exit 2
fi
valid_until=$1
shift
DATABASE_READER_VERIFIER=$(perl "$here/scram-sha-256.pl" DATABASE_READER_PASSWORD)
export DATABASE_READER_VERIFIER
# psql needs only the verifier: it does not inherit the password.
unset DATABASE_READER_PASSWORD
exec psql --no-psqlrc --quiet --set=reader_valid_until="$valid_until" \
    --file="$here/database-quiet.sql" --file="$here/database-reader.sql" "$@"
