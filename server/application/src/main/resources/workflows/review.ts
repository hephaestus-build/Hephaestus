import { parallel, phase, workflow, type Practice, type Result } from "@hephaestus/workflow";
import { save } from "@hephaestus/workflow/review";

export const meta = { name: "Review", phases: [{ title: "Practices" }] };

export default async function review({ practices }: { practices: Practice[] }) {
	phase("Practices");
	await parallel(
		practices.map((practice) => async () => {
			let answer: Result | Error;
			try {
				answer = await workflow<Result>(practice.workflow, { practice: { ...practice } });
			} catch (error) {
				answer = error instanceof Error ? error : new Error(String(error));
			}
			await save(practice, answer);
		}),
	);
}
