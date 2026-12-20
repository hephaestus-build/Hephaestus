import { repositoryPath } from "./paths.ts";
import { application, owners, root, type Sources } from "./plan.ts";

// Split the original ID once. A replacement must never become input to a second
// replacement. The fallback consumes one character, including unmatched punctuation.
const binary = `${root.replaceAll(".", "[.]")}(?:[.][a-z][a-z0-9_]*)+[.][A-Z][a-zA-Z0-9_$]*`;
const token = `(?<![^.,()])${binary}(?![^.,()])|.`;
export const supportedClass = new RegExp(`^${binary}$`, "u");

function sql(pairs: Sources, fixed: ReadonlySet<string>) {
	const rows = [...pairs].map(([from, to]) => `('${from}', '${to}')`).toSorted();
	const exclude =
		fixed.size === 0
			? ""
			: ` WHERE listener_id NOT IN (${[...fixed]
					.toSorted()
					.map((id) => `'${id}'`)
					.join(", ")})`;
	return `WITH classes(old_name, new_name) AS (
    VALUES
        ${rows.join(",\n        ")}
), listeners AS (
    SELECT ids.listener_id,
           string_agg(coalesce(c.new_name, part[1]), '' ORDER BY pos) AS new_id
      FROM (SELECT DISTINCT listener_id FROM event_publication${exclude}) ids
     CROSS JOIN LATERAL regexp_matches(ids.listener_id, '${token}', 'g')
           WITH ORDINALITY AS parts(part, pos)
      LEFT JOIN classes c ON c.old_name = part[1]
     GROUP BY ids.listener_id
), changes AS (
    SELECT p.id, coalesce(c.new_name, p.event_type) AS event_type,
           coalesce(l.new_id, p.listener_id) AS listener_id
      FROM event_publication p
      LEFT JOIN classes c ON c.old_name = p.event_type
      LEFT JOIN listeners l ON l.listener_id = p.listener_id
     WHERE c.old_name IS NOT NULL OR l.new_id <> p.listener_id
)
UPDATE event_publication p
   SET event_type = changes.event_type, listener_id = changes.listener_id
  FROM changes
 WHERE changes.id = p.id;`;
}

export function migration(owner: string, pairs: Sources, fixed: ReadonlySet<string>) {
	if (pairs.size === 0) {
		return;
	}
	const reverse = new Map([...pairs].map(([from, to]) => [to, from]));
	if (reverse.size !== pairs.size || [...pairs.keys()].some((from) => reverse.has(from))) {
		throw new Error("Ambiguous event_publication class mapping");
	}
	// A replay of the same move on a feature branch must produce the same path and ID.
	const index = ["pilot", "all", ...owners].indexOf(owner);
	// The whole move ran twice. The second run brings every class to one of the twelve owners or the platform.
	const timestamp = Date.UTC(2026, 11, owner === "all" ? 20 : 18, 9, 0, index);
	const prefix = new Date(timestamp).toISOString().replaceAll(/\D/gu, "").slice(0, 14);
	const file = `${application}src/main/resources/db/changelog/next/${prefix}-move-${owner === "all" ? "twelve-owners" : owner}.xml`;
	const xml = `<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog xmlns="http://www.liquibase.org/xml/ns/dbchangelog" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog https://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
    <changeSet id="${timestamp}-1" author="hephaestus">
        <sql><![CDATA[
${sql(pairs, fixed)}
        ]]></sql>
        <rollback>
            <sql><![CDATA[
${sql(reverse, fixed)}
            ]]></sql>
        </rollback>
    </changeSet>
</databaseChangeLog>
`;
	return { file, xml };
}

// db:reorder can advance only the timestamp. Extra files still fail the proof.
// A glob returns native separators, so each candidate becomes a Git path before the comparison.
export function migrationPath(expected: string, paths: Iterable<string>) {
	const stamp = /\/\d{14}-move-/u;
	for (const candidate of paths) {
		const file = repositoryPath(candidate);
		if (
			file >= expected &&
			file.replace(stamp, "/") === expected.replace(stamp, "/") &&
			stamp.test(file)
		) {
			return file;
		}
	}
	return expected;
}
