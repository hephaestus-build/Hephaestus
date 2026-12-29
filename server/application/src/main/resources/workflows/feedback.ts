import { agent, parallel, z, type FeedbackWorkflow, type Meta } from "@hephaestus/workflow";

export const meta = { name: "Write feedback", phases: [] } satisfies Meta;

const nothing = z.strictObject({ nothing: z.literal(true) });
const ids = z.array(z.string().min(1)).min(1);
const work = z.union([
	nothing,
	z.strictObject({
		text: z.string().min(1),
		results: ids,
		notes: z.array(
			z.strictObject({ result: z.string(), evidence: z.int().nonnegative(), text: z.string() }),
		),
	}),
]);
const page = z.union([
	nothing,
	z.strictObject({
		cards: z
			.array(
				z.strictObject({
					practice: z.string().min(1),
					title: z.string().min(1),
					text: z.string().min(1),
					nextStep: z.string().min(1).optional(),
					results: ids,
				}),
			)
			.min(1),
	}),
]);

export default (async ({ readers }) => {
	for (const place of ["WORK", "PAGE"] as const) {
		await parallel(
			readers
				.filter((reader) => reader.place === place)
				.map(
					({ id }) =>
						async () =>
							place === "WORK"
								? agent("Write feedback on the current work.", { reader: id, schema: work })
								: agent("Write cards for the practice page.", { reader: id, schema: page }),
				),
		);
	}
}) satisfies FeedbackWorkflow;
