import { registerDomainAccess } from "./domain-access.ts";
import type { JobFiles, ReadRequest, ReadValues } from "./ipc.ts";
import type { ReadingContext } from "./practice-script.ts";

export interface ProgramPort {
	read: <R extends ReadRequest>(request: R) => Promise<ReadValues[R["op"]]>;
}

/** What the kits take: the work that a program reads, with the reads that the host answers. */
export function readingContext<W extends Omit<ReadingContext, "evidence">>(
	work: W,
	files: JobFiles | null,
	{ read }: ProgramPort,
): W & ReadingContext {
	const from = {
		...work,
		evidence: {
			record: async (name: string) => read({ op: "record", name }),
			citeRecord: async (name: string, startLine: number, endLine?: number) =>
				read({
					op: "cite",
					source: "record",
					name,
					startLine,
					...(endLine === undefined ? {} : { endLine }),
				}),
		},
	};
	registerDomainAccess(from, files, { read });
	return from;
}
