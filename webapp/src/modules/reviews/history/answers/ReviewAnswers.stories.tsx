import { Link } from "@tanstack/react-router";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type {
	AskedCriterion,
	Dispute,
	RecordedCheck,
	ReviewAnswers as Answers,
	WorkEvidence,
	WorkFinding,
} from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { ReviewAnswers } from "./ReviewAnswers";
import { loadReviewForms } from "./ReviewForms";

const ADA = { id: 7, name: "Ada Lovelace", login: "ada" };
const GRACE = { id: 8, name: "Grace Hopper", login: "grace" };
const WORK = "https://github.com/hephaestus/members/pull/12";

const quoted = (quote: string, place: Partial<WorkEvidence> = {}): WorkEvidence => ({
	kind: "LOCATION",
	ofReviewedWork: true,
	quoteErased: false,
	partType: "comment",
	open: true,
	url: WORK,
	quote,
	...place,
});

const check = (
	id: string,
	fields: Partial<RecordedCheck> & Pick<RecordedCheck, "status">,
): RecordedCheck => ({
	id,
	partType: "comment",
	partKey: id,
	fromPerson: false,
	recordedAt: daysBefore(1),
	people: [GRACE],
	evidence: [],
	disputes: [],
	...fields,
});

const disputed = (fields: Partial<Dispute> = {}): Dispute => ({
	id: "d1",
	about: "ANSWER",
	reason: "The line that it stands on is the thing to change, so the comment is clear.",
	author: "Grace Hopper",
	own: false,
	createdAt: daysBefore(1),
	...fields,
});

const clarity = (fields: Partial<AskedCriterion> = {}): AskedCriterion => ({
	key: "comment-clarity",
	question: "Does the comment say what to change and why?",
	expectation: "The comment says what to change or answer, and why.",
	subjectType: "comment",
	responsibleRole: "author",
	form: "RUBRIC",
	options: [
		{
			key: "unclear",
			label: "Unclear",
			description: "Neither is there, so the author has to ask.",
			interpretation: "NOT_MET",
		},
		{
			key: "partly_clear",
			label: "Partly clear",
			description: "One of the two is there.",
			interpretation: "PARTLY_MET",
		},
		{
			key: "clear",
			label: "Clear",
			description: "The comment says what to change and why.",
			interpretation: "MET",
		},
	],
	complete: true,
	checks: [],
	notChecked: [],
	...fields,
});

const UNCLEAR = check("c1", {
	status: "ANSWERED",
	optionKey: "unclear",
	explanation: "The comment names neither the change nor the reason.",
	evidence: [quoted("Fix this.")],
});

const CLEAR = check("c2", {
	status: "ANSWERED",
	optionKey: "clear",
	people: [ADA],
	evidence: [
		quoted("Throws on an empty list. Return early before line 41."),
		quoted("const first = members[0].name;", {
			partType: "changed_file",
			partKey: "src/members/MemberLookup.ts",
			startLine: 41,
			endLine: 41,
		}),
	],
});

const THANKS = check("c3", {
	status: "NOT_APPLICABLE",
	explanation: "The comment says thanks and wants nothing.",
	evidence: [quoted("Thanks, looks good!")],
});

const problem = (fields: Partial<WorkFinding> = {}): WorkFinding => ({
	id: "f1",
	versionId: "f1-1",
	kind: "NEGATIVE",
	severity: "MINOR",
	quoteHidden: false,
	state: "ACTIVE",
	statement: "“Fix this.” leaves the author to guess what is wrong.",
	explanation: "The author has to ask, and the next reviewer cannot tell either.",
	basis: [{ slug: "clear-comments", name: "Clear review comments" }],
	learning: [
		{ slug: "clear-comments", name: "Clear review comments" },
		{ slug: "kind-comments", name: "Respectful review comments" },
	],
	partType: "comment",
	explains: ["c1"],
	evidence: [quoted("Fix this.")],
	disputes: [],
	...fields,
});

const review = (criteria: AskedCriterion[], findings: WorkFinding[] = []): Answers => ({
	criteria,
	findings,
});

const meta = preview.meta({
	component: ReviewAnswers,
	loaders: [loadReviewForms],
	parameters: { layout: "padded" },
	// The width that the page of a review gives it.
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
	args: {
		answers: review(
			[
				clarity({
					checks: [UNCLEAR, CLEAR, THANKS],
					notChecked: [
						{ reason: "TOO_LARGE", count: 1 },
						{ reason: "NOT_REVIEWED", count: 2 },
					],
				}),
			],
			[problem()],
		),
		practiceLink: (slug) => <Link to="/" hash={slug} />,
		onDispute: fn(async () => null),
		onWithdraw: fn(async () => null),
	},
});

/**
 * Three comments. The Finding comes first, and then the comment that it is about. The clear comment
 * and the thanks are folded, each with its number.
 */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const [findings, checks] = canvas.getAllByRole("heading", { level: 2 });
		await expect(findings).toHaveTextContent("Findings");
		await expect(checks).toHaveTextContent("Checks");
		await expect(canvas.getByText("1 open")).toBeVisible();
		await expect(canvas.getByText("3 Checks", { selector: "p" })).toBeVisible();
		await expect(
			canvas.getByRole("heading", {
				level: 3,
				name: "“Fix this.” leaves the author to guess what is wrong.",
			}),
		).toBeVisible();
		await expect(canvas.getByText(/^Explains the answer “Unclear” to/u)).toHaveTextContent(
			"Explains the answer “Unclear” to Does the comment say what to change and why?",
		);
		await expect(
			canvas.getByText("Not checked: 1 too large to read, 2 not reviewed."),
		).toBeVisible();
		await expect(canvas.getByText("Does not apply to 1")).toBeVisible();
		// Only the comment that falls short is open, with what the question expects.
		await expect(canvas.getAllByRole("heading", { level: 3, name: /^Comment/u })).toHaveLength(1);
		await expect(canvas.getAllByText(/^Expected: /u)).toHaveLength(1);
		await expect(canvas.queryByText(/still counts/u)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "As expected: 1 answer" }));
		await expect(
			canvas.getByText("Throws on an empty list. Return early before line 41."),
		).toBeVisible();
		await expect(canvas.getByText("src/members/MemberLookup.ts, line 41")).toBeVisible();
		// An answer that meets the expectation does not repeat it.
		await expect(canvas.getAllByText(/^Expected: /u)).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Does not apply: 1 Check" }));
		await expect(canvas.getByText("Thanks, looks good!")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Clear review comments" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Respectful review comments" })).toBeVisible();
		// Only an admin decides.
		await expect(canvas.queryByRole("button", { name: "Decide" })).toBeNull();
	},
});

/** After the next push, a question that still does not apply stays closed. The tool sent no name of its author. */
export const AfterTheNextPush = meta.story({
	args: {
		answers: review([
			clarity({
				checks: [
					{ ...CLEAR, before: { status: "ANSWERED", optionKey: "clear", endReason: "REPLACED" } },
					{
						...THANKS,
						people: [{ id: 9 }],
						before: { status: "NOT_APPLICABLE", endReason: "REPLACED" },
					},
				],
			}),
		]),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Thanks, looks good!")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Does not apply: 1 Check" }));
		await expect(canvas.getByText("Unknown person")).toBeVisible();
	},
});

/** The reader says what is wrong with an answer. Without a reason there is nothing to save. */
export const DisputeAnAnswer = meta.story({
	args: { answers: review([clarity({ checks: [UNCLEAR] })]) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Dispute" }));
		const form = within(
			canvas.getByRole("form", { name: "Dispute: Does the comment say what to change and why?" }),
		);
		await expect(form.getByRole("button", { name: "Dispute" })).toBeDisabled();
		await userEvent.click(form.getByRole("radio", { name: "It names the wrong person" }));
		await userEvent.type(form.getByRole("textbox", { name: "Why?" }), "Ada wrote this one.");
		await userEvent.click(form.getByRole("button", { name: "Dispute" }));
		await expect(args.onDispute).toHaveBeenCalledWith({
			target: "c1",
			about: "PERSON",
			reason: "Ada wrote this one.",
		});
		await expect(await canvas.findByRole("button", { name: "Dispute" })).toBeVisible();
	},
});

/** When the server refuses it, the form keeps what the reader wrote. */
export const RefusedDispute = meta.story({
	args: {
		answers: review([clarity({ checks: [UNCLEAR] })]),
		onDispute: fn(async () => {
			throw new Error("refused");
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Dispute" }));
		const why = canvas.getByRole("textbox", { name: "Why?" });
		await userEvent.type(why, "It names the line.");
		await userEvent.click(canvas.getByRole("button", { name: "Dispute" }));
		await expect(await canvas.findByRole("button", { name: "Dispute" })).toBeEnabled();
		await expect(why).toHaveValue("It names the line.");
	},
});

/** The reader takes back what nobody has decided yet. */
export const TakeBack = meta.story({
	args: {
		answers: review([
			clarity({ checks: [{ ...UNCLEAR, disputes: [disputed({ own: true, author: undefined })] }] }),
		]),
	},
	play: async ({ args, canvas, userEvent }) => {
		// While the reader's own dispute waits, there is no second one to write.
		await expect(canvas.queryByRole("button", { name: "Dispute" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Take back" }));
		await expect(args.onWithdraw).toHaveBeenCalledWith("d1");
	},
});

/** An erasure removes who it was and what they wrote. The dispute stays. */
export const DisputedByAnErasedPerson = meta.story({
	args: {
		answers: review([
			clarity({
				checks: [{ ...UNCLEAR, disputes: [disputed({ author: undefined, reason: undefined })] }],
			}),
		]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown person disputed the answer.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Take back" })).not.toBeInTheDocument();
	},
});

/** An admin corrects the answer, and takes back the Finding that explained it. */
export const Decide = meta.story({
	args: {
		answers: review([clarity({ checks: [{ ...UNCLEAR, disputes: [disputed()] }] })], [problem()]),
		onDecide: fn(async () => null),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Decide" }));
		const form = within(canvas.getByRole("form", { name: /^Decide:/u }));
		await userEvent.click(form.getByRole("radio", { name: /correct the answer/u }));
		await userEvent.type(form.getByRole("textbox", { name: "Reason" }), "The line says it.");
		const save = form.getByRole("button", { name: "Save decision" });
		await expect(save).toBeDisabled();
		await userEvent.click(form.getByRole("radio", { name: "Clear" }));
		await userEvent.click(form.getByRole("checkbox", { name: /leaves the author to guess/u }));
		await userEvent.click(save);
		await expect(args.onDecide).toHaveBeenCalledWith("d1", {
			decision: "CORRECTED",
			reason: "The line says it.",
			answer: { status: "ANSWERED", optionKey: "clear" },
			withdrawnFindings: ["f1-1"],
		});
	},
});

/** Only who is named was wrong: the admin takes that person away. */
export const DecideAboutAPerson = meta.story({
	args: {
		answers: review([
			clarity({
				checks: [{ ...UNCLEAR, people: [ADA, GRACE], disputes: [disputed({ about: "PERSON" })] }],
			}),
		]),
		onDecide: fn(async () => null),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Decide" }));
		await userEvent.click(canvas.getByRole("radio", { name: /correct the answer/u }));
		await userEvent.click(canvas.getByRole("checkbox", { name: "Grace Hopper" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Reason" }), "Ada wrote it alone.");
		await userEvent.click(canvas.getByRole("button", { name: "Save decision" }));
		await expect(args.onDecide).toHaveBeenCalledWith("d1", {
			decision: "CORRECTED",
			reason: "Ada wrote it alone.",
			people: [7],
		});
	},
});

/** The corrected answer stands in the place of the earlier one and says so. */
export const Corrected = meta.story({
	args: {
		answers: review(
			[
				clarity({
					checks: [
						{
							...UNCLEAR,
							optionKey: "clear",
							explanation: undefined,
							fromPerson: true,
							before: { status: "ANSWERED", optionKey: "unclear", endReason: "CORRECTED" },
							disputes: [
								disputed({
									own: true,
									decision: "CORRECTED",
									decisionReason: "The line is the thing to change.",
									decidedAt: daysBefore(0),
								}),
							],
						},
					],
				}),
			],
			[problem({ state: "WITHDRAWN", explains: ["c1"] })],
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText("A person gave this answer. Before, it was “Unclear”."),
		).toBeVisible();
		await expect(canvas.getByText("The line is the thing to change.")).toBeVisible();
		await expect(canvas.getByText("This review has no open Finding.")).toBeVisible();
		await expect(canvas.getByText(/^Withdrawn Finding:/u)).toHaveTextContent(
			"Withdrawn Finding: “Fix this.” leaves the author to guess what is wrong.",
		);
		// The withdrawn Finding is folded away, so nothing leads to it.
		await expect(
			canvas.queryByRole("link", { name: /leaves the author/u }),
		).not.toBeInTheDocument();
		// A record that no longer counts offers no dispute.
		await userEvent.click(canvas.getByRole("button", { name: "No longer open: 1 Finding" }));
		await expect(canvas.getByText("Withdrawn", { exact: true })).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: "Dispute" })).toHaveLength(1);
	},
});

/** Words from work that the reader cannot open stay closed. The answer stays visible. */
export const ClosedSource = meta.story({
	args: {
		answers: review([
			clarity({
				checks: [
					{
						...CLEAR,
						evidence: [
							{
								kind: "LOCATION",
								ofReviewedWork: false,
								partType: "comment",
								quoteErased: false,
								open: false,
							},
							{
								kind: "SEARCH",
								ofReviewedWork: true,
								quoteErased: false,
								open: true,
								searchedCount: 4,
							},
							{
								kind: "SEARCH",
								ofReviewedWork: true,
								quoteErased: false,
								open: true,
								searchedFor: "a comment about access",
								searchedCount: 12,
							},
						],
					},
				],
			}),
		]),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "As expected: 1 answer" }));
		await expect(
			canvas.getByText("This rests on work that you can’t open, so its words are hidden."),
		).toBeVisible();
		await expect(canvas.getByText(/in 12 pieces of the work/u)).toBeVisible();
		await expect(canvas.getByText("Read the whole list: 4 pieces of the work.")).toBeVisible();
	},
});

/** A Finding can name a place and quote nothing. That is not the same as a quote whose words were removed. */
export const PlacesWithoutWords = meta.story({
	args: {
		answers: review(
			[],
			[
				problem({
					explains: [],
					evidence: [
						quoted("", { quote: undefined }),
						quoted("", {
							quote: undefined,
							quoteErased: true,
							partType: "changed_file",
							partKey: "src/members/MemberLookup.ts",
							startLine: 41,
							endLine: 43,
						}),
					],
				}),
			],
		),
	},
	play: async ({ canvas }) => {
		const [named, removed] = within(canvas.getByRole("list", { name: /^Evidence:/u })).getAllByRole(
			"listitem",
		);
		await expect(named).toHaveTextContent("Comment · Open the work");
		await expect(named).toHaveTextContent("No words are quoted here.");
		await expect(removed).toHaveTextContent("src/members/MemberLookup.ts, lines 41–43");
		await expect(removed).toHaveTextContent("The quoted words were removed.");
	},
});

/** The work itself asks for something, so there is one answer for each of its requirements. */
export const AnswersARequirement = meta.story({
	args: {
		answers: review([
			clarity({
				key: "requirement-met",
				question: "Does the change do what the issue asks for?",
				expectation: "The change does everything that the issue asks for.",
				form: "DECISION",
				subjectType: undefined,
				options: [
					{ key: "yes", label: "Yes", description: "The change does it.", interpretation: "MET" },
					{
						key: "no",
						label: "No",
						description: "The change does not do it.",
						interpretation: "NOT_MET",
					},
				],
				checks: [
					check("r1", {
						status: "ANSWERED",
						partType: undefined,
						partKey: undefined,
						optionKey: "no",
						requirement: "A removed member loses access at once.",
						evidence: [quoted("A removed member loses access at once.", { partType: "text" })],
					}),
				],
			}),
		]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Asked for:/u)).toBeVisible();
		await expect(canvas.getByText("Description")).toBeVisible();
	},
});

/** A number without an interpretation, an answer that could not be determined, and an older answer. */
export const OtherAnswers = meta.story({
	args: {
		answers: review([
			clarity({
				key: "open-threads",
				question: "How many review threads had no answer when the change merged?",
				form: "MEASUREMENT",
				unit: "review threads",
				options: [],
				expectation: undefined,
				responsibleRole: undefined,
				subjectType: undefined,
				checks: [
					check("m1", {
						status: "ANSWERED",
						partType: undefined,
						partKey: undefined,
						value: 1,
						total: 12,
						people: [],
					}),
				],
			}),
			clarity({
				complete: false,
				checks: [
					check("c4", { status: "INCONCLUSIVE", inconclusiveReason: "EVALUATORS_DISAGREE" }),
					{ ...UNCLEAR, endedAt: daysBefore(0), endReason: "SUBJECT_CHANGED" },
				],
			}),
		]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review threads: 1 of 12")).toBeVisible();
		await expect(canvas.getByText("Could not determine")).toBeVisible();
		await expect(canvas.getByText(/The work changed after this answer/u)).toBeVisible();
		await expect(
			canvas.getByText("Not checked: Hephaestus could not find everything to check."),
		).toBeVisible();
	},
});

/** A phone: names, paths and quotes wrap, and nothing runs out of the page. */
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "As expected: 1 answer" }));
		await expect(canvas.getByText("src/members/MemberLookup.ts, line 41")).toBeVisible();
		await expectNoPageOverflow();
	},
});

const REVIEWER = { login: "reviewer", name: "Reviewer", url: "https://github.com/reviewer" };
const RAISE =
	"An import sends 40 records at once, so a limit of ten drops 30 of them. Raise it to 100.";

/** The question about clarity as the catalog declares it: one of the two is enough. */
const asksForClarity = (fields: Partial<AskedCriterion> = {}): AskedCriterion =>
	clarity({
		expectation:
			"The comment says what is wrong or what to change, or asks a question that the author can answer.",
		options: [
			{
				key: "unclear",
				label: "Unclear",
				description: "Neither is there, so the author has to ask.",
				interpretation: "NOT_MET",
			},
			{
				key: "partly_clear",
				label: "One of the two",
				description:
					"One of the two is there: what to change without a reason, or a problem without anything to do about it.",
				interpretation: "MET",
			},
			{
				key: "clear",
				label: "Clear",
				description:
					"The author can tell what to change or answer, and the comment says why or names what goes wrong.",
				interpretation: "MET",
			},
		],
		...fields,
	});

const tone = (fields: Partial<AskedCriterion> = {}): AskedCriterion => ({
	key: "comment-tone",
	question: "Does the comment talk about the code and not about the person?",
	expectation: "The comment is about the code, and it asks, suggests or gives a reason.",
	subjectType: "comment",
	responsibleRole: "author",
	form: "CATEGORY",
	options: [
		{
			key: "about_the_person",
			label: "About the person",
			description: "It belittles, mocks or blames the author.",
			interpretation: "NOT_MET",
		},
		{
			key: "order",
			label: "A bare order",
			description: "It tells the author what to do, without a reason and without leaving a choice.",
			interpretation: "PARTLY_MET",
		},
		{
			key: "about_the_code",
			label: "About the code",
			description:
				"It speaks about the code, as a question, a suggestion or a statement with a reason.",
			interpretation: "MET",
		},
	],
	complete: true,
	checks: [],
	notChecked: [],
	...fields,
});

const RISK: AskedCriterion = {
	key: "risk-looked-at",
	question: "Does the review say what was checked?",
	form: "DECISION",
	options: [],
	complete: false,
	checks: [],
	notChecked: [],
};

/** One recorded comment of the course: its Check of one question. */
const said = (
	id: string,
	comment: number,
	fields: Partial<RecordedCheck> & Pick<RecordedCheck, "status">,
	quote?: string,
): RecordedCheck =>
	check(id, {
		partKey: `review:${comment}`,
		people: [REVIEWER],
		evidence: quote === undefined ? [] : [quoted(quote, { partKey: `review:${comment}` })],
		...fields,
	});

const NOTHING = { status: "NOT_APPLICABLE", explanation: "It asks for nothing." } as const;

const NAMES_NO_CHANGE = problem({
	statement: "The comment does not name the change that it asks for.",
	explanation: undefined,
	explains: ["C4"],
	evidence: [quoted("Fix this.", { partKey: "review:903" })],
});

const TONE_CHECKS = [
	said("C5", 900, NOTHING),
	said("C6", 901, NOTHING),
	said("C7", 902, { status: "ANSWERED", optionKey: "about_the_code" }, RAISE),
	said("C8", 903, { status: "ANSWERED", optionKey: "order" }, "Fix this."),
];

/**
 * The first review of four comments. Two ask for nothing, one is clear, and "Fix this." is neither
 * clear nor more than an order. The third question found nothing to ask about and says why.
 */
export const FirstReview = meta.story({
	args: {
		answers: review(
			[
				asksForClarity({
					checks: [
						said("C1", 900, NOTHING),
						said("C2", 901, NOTHING),
						said("C3", 902, { status: "ANSWERED", optionKey: "clear" }, RAISE),
						said("C4", 903, { status: "ANSWERED", optionKey: "unclear" }, "Fix this."),
					],
				}),
				tone({ checks: TONE_CHECKS }),
				RISK,
			],
			[NAMES_NO_CHANGE],
		),
	},
	play: async ({ canvas, userEvent }) => {
		// The comment stands once, with both of its questions below it.
		const comment = canvas.getByRole("heading", { level: 3, name: "Comment “Fix this.”" });
		const card = within(comment.closest("article") ?? comment);
		await expect(card.getAllByText("Fix this.")).toHaveLength(1);
		// The Finding leads to the comment, and the answer of the comment leads back to the Finding.
		const finding = canvas.getByRole("heading", {
			level: 3,
			name: "The comment does not name the change that it asks for.",
		});
		await expect(
			canvas.getByRole("link", { name: "Does the comment say what to change and why?" }),
		).toHaveAttribute("href", `#${comment.closest("article")?.id ?? ""}`);
		await expect(
			card.getByRole("link", { name: "The comment does not name the change that it asks for." }),
		).toHaveAttribute("href", `#${finding.closest("article")?.id ?? ""}`);
		await expect(card.getAllByRole("heading", { level: 4 })).toHaveLength(2);
		await expect(card.getByText("Unclear")).toBeVisible();
		await expect(card.getByText("A bare order")).toBeVisible();
		await expect(card.getAllByRole("link", { name: /^Reviewer/u })).toHaveLength(1);
		// One quiet action for each answer, and one for the Finding.
		await expect(card.getAllByRole("button", { name: "Dispute" })).toHaveLength(2);
		await expect(canvas.getAllByRole("button", { name: "Dispute" })).toHaveLength(3);
		await expect(
			card.getByRole("button", {
				name: "Dispute",
				description: "Does the comment say what to change and why?",
			}),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "As expected: 2 answers" })).toBeVisible();
		await expect(canvas.getByText("No Check")).toBeVisible();
		await expect(
			canvas.getByText("Not checked: Hephaestus could not find everything to check."),
		).toBeVisible();
		// Each answer has the icon of its badge, and a colour only from its interpretation.
		const answers = canvas.getByRole("list", {
			name: "Answers: Does the comment say what to change and why?",
		});
		await expect(
			within(answers)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["1 Unclear", "0 One of the two", "1 Clear"]);
		const bar = answers.previousElementSibling;
		await expect(bar).toHaveAttribute("aria-hidden", "true");
		await expect([...(bar?.children ?? [])].map((part) => part.className)).toStrictEqual([
			expect.stringContaining("bg-warning"),
			expect.stringContaining("bg-success"),
		]);
		// The review kept no words of a comment that asks for nothing, so its author tells it apart.
		await userEvent.click(canvas.getByRole("button", { name: "Does not apply: 4 Checks" }));
		await expect(
			canvas.getAllByRole("heading", { level: 3, name: "Comment by Reviewer" }),
		).toHaveLength(2);
	},
});

/**
 * An admin agreed with the dispute: the answer is now "Clear" and says who gave it, the dispute keeps
 * its decision, and the Finding is withdrawn.
 */
export const AfterTheCorrection = meta.story({
	args: {
		answers: review(
			[
				asksForClarity({
					checks: [
						said("C1", 900, NOTHING),
						said("C2", 901, NOTHING),
						said("C3", 902, { status: "ANSWERED", optionKey: "clear" }, RAISE),
						said(
							"C9",
							903,
							{
								status: "ANSWERED",
								optionKey: "clear",
								fromPerson: true,
								before: { status: "ANSWERED", optionKey: "unclear", endReason: "CORRECTED" },
								disputes: [
									disputed({
										own: true,
										author: undefined,
										reason: "The comment above it names the same line and says what to change.",
										decision: "CORRECTED",
										decisionReason:
											"Both comments are about one line, so the author knows what to change.",
										decidedAt: daysBefore(0),
									}),
								],
							},
							"Fix this.",
						),
					],
				}),
				tone({ checks: TONE_CHECKS }),
				RISK,
			],
			[{ ...NAMES_NO_CHANGE, versionId: "f1-2", state: "WITHDRAWN", explains: [] }],
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("This review has no open Finding.")).toBeVisible();
		await expect(
			canvas.getByText("A person gave this answer. Before, it was “Unclear”."),
		).toBeVisible();
		await expect(
			canvas.getByText("Both comments are about one line, so the author knows what to change."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "No longer open: 1 Finding" }));
		const finding = canvas.getByRole("heading", {
			name: "The comment does not name the change that it asks for.",
		});
		// The withdrawn Finding names no Check any more, and does not say that it came from none.
		await expect(finding.closest("article")).not.toHaveTextContent(/Not from a Check|Explains/u);
	},
});

/**
 * The review after the next push. The corrected answer stands, so the review did not ask that
 * question about the comment again, and says so once.
 */
export const AfterTheNextReview = meta.story({
	args: {
		answers: review([
			asksForClarity({
				checks: [
					said("C10", 900, NOTHING),
					said("C11", 901, NOTHING),
					said("C12", 902, { status: "ANSWERED", optionKey: "clear" }, RAISE),
				],
				notChecked: [{ reason: "CORRECTION_STANDS", count: 1 }],
			}),
			tone({
				checks: [
					said("C13", 900, NOTHING),
					said("C14", 901, NOTHING),
					said("C15", 902, { status: "ANSWERED", optionKey: "about_the_code" }, RAISE),
					said("C16", 903, { status: "ANSWERED", optionKey: "order" }, "Fix this."),
				],
			}),
			RISK,
		]),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByText("Not checked: 1 corrected by a person, and still right."),
		).toHaveLength(1);
		const comment = canvas.getByRole("heading", { level: 3, name: "Comment “Fix this.”" });
		await expect(
			within(comment.closest("article") ?? comment).getAllByRole("heading", { level: 4 }),
		).toHaveLength(1);
	},
});

/**
 * A question that only informs. It declares no expectation, so no answer has a colour, and nothing
 * says which answer is the better one.
 */
export const WithoutAnExpectation = meta.story({
	args: {
		answers: review([
			tone({
				key: "comment-kind",
				question: "What does the comment ask for?",
				expectation: undefined,
				options: [
					{
						key: "change",
						label: "A change",
						description: "It asks the author to change the code.",
					},
					{ key: "answer", label: "An answer", description: "It asks the author a question." },
					{ key: "look", label: "A second look", description: "It points at a possible problem." },
				],
				checks: [
					said("K1", 900, NOTHING),
					said("K2", 901, NOTHING),
					said("K3", 902, { status: "ANSWERED", optionKey: "change" }, RAISE),
					said("K4", 903, { status: "ANSWERED", optionKey: "change" }, "Fix this."),
				],
			}),
		]),
	},
	play: async ({ canvas }) => {
		// Hephaestus cannot call these answers expected, so the two comments stay in sight.
		await expect(canvas.getByRole("button", { name: "Other answers: 2" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await expect(canvas.getByText("Fix this.")).toBeVisible();
		// The counts stand without a bar: its parts would differ in nothing but their order.
		const answers = canvas.getByRole("list", { name: /^Answers:/u });
		await expect(answers.previousElementSibling?.tagName).toBe("H3");
		await expect(
			within(answers)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["2 A change", "0 An answer", "0 A second look"]);
	},
});

const WORDS = [
	"`parseLimit` returns NaN for an empty string. Return the default before the loop.",
	"This query runs once for each member. Load the members in one query, because a team has hundreds.",
	"The name `data` says nothing here. Call it `pendingInvites`, as the caller does.",
	"An admin can lose the last owner role here. Refuse the change when no owner remains.",
	"The retry has no limit, so a dead server keeps the job alive. Stop after three tries.",
	"This test passes without the fix. Assert the count after the second import.",
];

/** Which of the forty comments fall short, and how. Every other one is clear and about the code. */
const SHORT: Record<number, { quote: string; clarity?: string; tone?: string }> = {
	3: { quote: "Fix this.", clarity: "unclear", tone: "order" },
	17: { quote: "Why?", clarity: "unclear" },
	24: { quote: "Rename it.", clarity: "partly_clear", tone: "order" },
	31: { quote: "You never read the guide, do you?", clarity: "unclear", tone: "about_the_person" },
};

const forty = Array.from({ length: 40 }, (_, index) => {
	const comment = index + 1;
	const short = SHORT[comment];
	const quote = short?.quote ?? `Line ${40 + comment * 3}: ${WORDS[index % WORDS.length] ?? ""}`;
	const one = (id: string, fields: Partial<RecordedCheck> & Pick<RecordedCheck, "status">) =>
		check(id, {
			partKey: `review:${comment}`,
			people: [comment % 2 === 0 ? ADA : GRACE],
			evidence: [quoted(quote, { partKey: `review:${comment}` })],
			...fields,
		});
	if (comment % 5 === 0) {
		const thanks = { status: "NOT_APPLICABLE", explanation: "It asks for nothing." } as const;
		return {
			clarity: one(`a${comment}`, { ...thanks, evidence: [quoted("Thanks, that works.")] }),
			tone: one(`b${comment}`, { ...thanks, evidence: [quoted("Thanks, that works.")] }),
		};
	}
	return {
		clarity:
			comment === 22
				? one(`a${comment}`, { status: "INCONCLUSIVE", inconclusiveReason: "EVALUATORS_DISAGREE" })
				: one(`a${comment}`, {
						status: "ANSWERED",
						optionKey: short?.clarity ?? "clear",
						disputes: comment === 28 ? [disputed({ author: undefined, reason: undefined })] : [],
					}),
		tone:
			comment === 7
				? one(`b${comment}`, { status: "NOT_APPLICABLE", explanation: "It is a question." })
				: one(`b${comment}`, { status: "ANSWERED", optionKey: short?.tone ?? "about_the_code" }),
	};
});

/**
 * Forty comments. Three Findings come first. Six comments are open: four fall short, one has no
 * answer, and one is disputed. The other 34 are folded, each kind with the number of its answers.
 */
export const FortyComments = meta.story({
	args: {
		answers: review(
			[
				asksForClarity({
					checks: forty.map((comment) => comment.clarity),
					notChecked: [{ reason: "TOO_LARGE", count: 2 }],
				}),
				tone({ checks: forty.map((comment) => comment.tone) }),
			],
			[
				problem({
					id: "f31",
					versionId: "f31-1",
					severity: "MAJOR",
					statement: "The comment is about the author, and not about the change.",
					explanation: "A comment about the person gives the author nothing to change in the code.",
					basis: [{ slug: "kind-comments", name: "Respectful review comments" }],
					learning: [],
					explains: ["b31"],
					evidence: [quoted("You never read the guide, do you?", { partKey: "review:31" })],
				}),
				problem({ id: "f3", versionId: "f3-1", explains: ["a3"] }),
				problem({
					id: "f17",
					versionId: "f17-1",
					statement: "“Why?” does not say what the reviewer wants to know.",
					explains: ["a17"],
					evidence: [quoted("Why?", { partKey: "review:17" })],
				}),
			],
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 open")).toBeVisible();
		await expect(canvas.getByText("80 Checks", { selector: "p" })).toBeVisible();
		// Six comments are open, and no two of their headings are the same.
		const open = canvas.getAllByRole("heading", { level: 3, name: /^Comment “/u });
		await expect(open).toHaveLength(6);
		await expect(new Set(open.map((heading) => heading.textContent)).size).toBe(6);
		// A heading says only the start of a long comment.
		await expect(
			canvas.getByRole("heading", {
				level: 3,
				name: "Comment “Line 106: An admin can lose the last owner role here. Refuse…”",
			}),
		).toBeVisible();
		// A Finding of a comment that is open leads to it.
		await expect(
			canvas.getAllByRole("link", { name: "Does the comment say what to change and why?" }),
		).toHaveLength(2);
		// One clear comment has a question that does not apply. It is folded with its one answer.
		await expect(canvas.getByRole("button", { name: "As expected: 51 answers" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Does not apply: 16 Checks" })).toBeVisible();
		await expect(canvas.getByText("Not checked: 2 too large to read.")).toBeVisible();
	},
});

/**
 * A problem that a later version of the work no longer shows. Its Check is folded with the others
 * that are as expected, so the Finding names the answer without a way to it.
 */
export const ResolvedFinding = meta.story({
	args: {
		answers: review(
			[clarity({ checks: [CLEAR] })],
			[problem({ state: "RESOLVED", explains: ["c2"] })],
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "No longer open: 1 Finding" }));
		await expect(canvas.getByText(/^Explains the answer “Clear” to/u)).toBeVisible();
		await expect(
			canvas.queryByRole("link", { name: "Does the comment say what to change and why?" }),
		).not.toBeInTheDocument();
	},
});

/** A later review found the same thing in other words. The admin reads, corrects and sends back what it says today. */
export const DecideAboutAFindingThatChanged = meta.story({
	args: {
		answers: review(
			[clarity({ checks: [UNCLEAR] })],
			[
				problem({
					now: {
						versionId: "f1-2",
						state: "ACTIVE",
						statement: "The comment names no line.",
						quoteHidden: false,
					},
					disputes: [disputed({ about: "CLAIM" })],
				}),
			],
		),
		onDecide: fn(async () => null),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("The comment names no line.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Decide" }));
		const form = within(canvas.getByRole("form", { name: /^Decide:/u }));
		await userEvent.click(form.getByRole("radio", { name: /correct the sentence/u }));
		const sentence = form.getByRole("textbox", { name: "What is right instead?" });
		await expect(sentence).toHaveValue("The comment names no line.");
		await userEvent.clear(sentence);
		await userEvent.type(sentence, "The comment gives no reason.");
		await userEvent.type(form.getByRole("textbox", { name: "Reason" }), "It names the line.");
		await userEvent.click(form.getByRole("button", { name: "Save decision" }));
		await expect(args.onDecide).toHaveBeenCalledWith("d1", {
			decision: "CORRECTED",
			reason: "It names the line.",
			statement: "The comment gives no reason.",
			findingVersion: "f1-2",
		});
	},
});

/** The server puts these words where the quote is. */
const HIDDEN_QUOTE =
	"The comment “[This quote is hidden because you can’t open its source now.]” names no change.";

/** The sentence quotes work that the admin cannot open. They still withdraw the Finding or let it stand. */
export const DecideAboutAFindingWithAHiddenQuote = meta.story({
	args: {
		answers: review(
			[clarity({ checks: [UNCLEAR] })],
			[
				problem({
					statement: HIDDEN_QUOTE,
					quoteHidden: true,
					disputes: [disputed({ about: "CLAIM" })],
				}),
			],
		),
		onDecide: fn(async () => null),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Decide" }));
		const form = within(canvas.getByRole("form", { name: /^Decide:/u }));
		await expect(form.getByText(HIDDEN_QUOTE)).toBeVisible();
		await expect(form.getByText(/You can’t correct this sentence/u)).toBeVisible();
		await expect(form.queryByRole("radio", { name: /correct the sentence/u })).toBeNull();
		await userEvent.click(form.getByRole("radio", { name: /withdraw the Finding/u }));
		await userEvent.type(form.getByRole("textbox", { name: "Reason" }), "The plan changed.");
		await userEvent.click(form.getByRole("button", { name: "Save decision" }));
		await expect(args.onDecide).toHaveBeenCalledWith("d1", {
			decision: "WITHDRAWN",
			reason: "The plan changed.",
			findingVersion: "f1-1",
		});
	},
});

/** An admin withdrew the Finding after this review. It no longer counts here either. */
export const WithdrawnSince = meta.story({
	args: {
		answers: review(
			[clarity({ checks: [UNCLEAR] })],
			[
				problem({
					now: {
						versionId: "f1-2",
						state: "WITHDRAWN",
						statement: problem().statement,
						quoteHidden: false,
					},
				}),
			],
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("This review has no open Finding.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "No longer open: 1 Finding" }));
		await expect(canvas.getByText("Withdrawn")).toBeVisible();
	},
});

/** Two questions about one comment name different people, so each answer names its own. */
export const QuestionsThatNameDifferentPeople = meta.story({
	args: {
		answers: review([
			clarity({ checks: [UNCLEAR] }),
			tone({
				key: "answered-in-time",
				question: "Did the author of the change answer the comment?",
				responsibleRole: "change_author",
				checks: [
					check("t1", {
						partKey: "c1",
						status: "ANSWERED",
						optionKey: "about_the_code",
						people: [ADA],
						evidence: [quoted("Fix this.")],
					}),
				],
			}),
		]),
	},
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByRole("heading", { level: 4 });
		await expect(first?.parentElement).toHaveTextContent(/^Author:.*Grace Hopper/u);
		await expect(second?.parentElement).toHaveTextContent(/^Change author:.*Ada Lovelace/u);
		// The words of the comment still stand once.
		await expect(canvas.getAllByText("Fix this.")).toHaveLength(1);
	},
});

/**
 * The comment was edited and now asks for nothing. The review before called it unclear, so the Check
 * stays open and says what it was. A question that did not apply before either stays folded.
 */
export const NoLongerApplies = meta.story({
	args: {
		answers: review([
			clarity({
				checks: [
					{
						...THANKS,
						id: "c1",
						partKey: "c1",
						before: { status: "ANSWERED", optionKey: "unclear", endReason: "REPLACED" },
					},
					{ ...THANKS, before: { status: "NOT_APPLICABLE", endReason: "REPLACED" } },
				],
			}),
		]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 3, name: /^Comment/u })).toHaveLength(1);
		await expect(canvas.getByText("In the review before, it was “Unclear”.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Does not apply: 1 Check" })).toBeVisible();
	},
});
