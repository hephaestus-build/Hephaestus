import { parallel, review, save, type Practice } from "@hephaestus/workflow/review";

export const meta = { name: "Review", phases: [{ title: "Practices" }, { title: "Feedback" }] };

export default async function reviewPractices({ practices }: { practices: Practice[] }) {
	await parallel(
		practices.map((practice) => async () => {
			let answer: unknown;
			try {
				answer = await review(practice, { phase: "Practices" });
			} catch (error) {
				answer = error;
			}
			await save(practice, answer);
		}),
	);
}
