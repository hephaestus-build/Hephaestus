import type { PeopleReads } from "@/domain/people/structure";

/**
 * What People reads from each tool, by provider. It is not on the tool's adapter, so that the pages
 * that show a tool's work do not load the reads of People.
 */
export const peopleReads = new Map(
	Object.values(
		import.meta.glob<PeopleReads>("../../integrations/*/people-reads.ts", {
			eager: true,
			import: "reads",
		}),
	).map((reads) => [reads.provider, reads]),
);
