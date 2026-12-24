/**
 * Private stays private: a question, a goal and private feedback are in no answer to anybody else and in no comment on
 * the work.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { found, reviewedWorkspace } from "./reviewed-workspace.ts";
import { readEverything, type Read } from "./routes.ts";
import { eventually, type Person } from "./server.ts";
import { comments, received } from "./stand-in.ts";

void test(
	"what a person writes and hears in private reaches nobody else",
	{ concurrency: true },
	async (t) => {
		const { people, workspace, place, secrets, onWork, review, ids, more } =
			await reviewedWorkspace();
		const { developer, colleague, owner, admin, instanceAdmin } = people;
		const retry = (feedback: string) => `${place}/practices/reviews/feedback/${feedback}/retry`;

		const reads: Read[] = [];
		const read = async (reader: Person) => {
			const { answers, notAsked } = await readEverything(reader, ids, more);
			reads.push(...answers);
			return { answers, notAsked };
		};
		let unasked: string[] = [];
		// Before the comment: the person's standings name one delivered feedback, and the comment would take the place of
		// the feedback for the conversation.
		await Promise.all([
			t.test("the person finds it, so a search of the answers would see it", async () => {
				const { answers, notAsked } = await read(developer);
				unasked = notAsked;
				assert.deepEqual(
					found(secrets, answers.map(({ text }) => text).join("\n")),
					Object.keys(secrets),
				);
			}),
			...Object.entries({ colleague, owner, admin, instanceAdmin }).map(async ([who, reader]) =>
				t.test(`no answer to the ${who} has any of it`, async () => {
					const { answers } = await read(reader);
					// Who cannot get in at all sees nothing either, and that would prove nothing.
					const seen = answers.filter(({ status }) => status === 200).map(({ text }) => text);
					const shown = reader === owner || reader === admin ? onWork : workspace.slug;
					assert.ok(
						seen.some((text) => text.includes(shown)),
						`the ${who} does not see ${shown}`,
					);
					assert.deepEqual(
						answers.flatMap(({ route, text }) =>
							found(secrets, text).map((name) => `${route}: ${name}`),
						),
						[],
					);
				}),
			),
		]);

		// A route that refuses the form of our value, or shows nobody anything, was not searched. The run says which.
		const answered = new Set(
			reads.filter(({ status }) => status === 200).map(({ route }) => route),
		);
		const silent = new Set(reads.map(({ route }) => route).filter((route) => !answered.has(route)));
		t.diagnostic(`${answered.size} routes searched`);
		t.diagnostic(`not asked, for want of a value: ${unasked.join(" ")}`);
		t.diagnostic(`asked, and no reader got an answer: ${[...silent].join(" ")}`);
		await t.test("each value has the form that its route takes", () => {
			const fits = new Set(reads.filter(({ status }) => status !== 400).map(({ route }) => route));
			const refused = [...silent].filter((route) => !fits.has(route));
			assert.deepEqual(refused, [], "give these routes a value that fits");
		});

		await t.test("the comment on the work has none of it", async () => {
			await owner.json("PUT", `${place}/connections/${workspace.connectionId}/token`, {
				token: `token-of-${workspace.slug}`,
			});
			// The owner tries it with the private feedback too. What counts is what arrives.
			for (const feedback of review.privateIds) {
				const { status } = await owner.request("POST", retry(feedback));
				assert.ok(status >= 400, "private feedback was sent again");
			}
			await owner.json("POST", retry(review.onWorkId));
			const posted = await eventually("the comment", async () => {
				const all = await comments(workspace.project);
				return all.length === 0 ? undefined : all;
			});
			assert.ok(posted.some((comment) => comment.includes(onWork)));
			const requests = await received();
			const sent = requests.map(({ path, body }) => `${path}\n${body}`).join("\n");
			assert.deepEqual(found(secrets, sent), []);
		});
	},
);
