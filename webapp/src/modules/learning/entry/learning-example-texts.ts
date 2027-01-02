import type { LearningPicture, LearningPlace, LearningType } from "@/api/types.gen";

/** One entry of the example workspace. The texts are the ones that Hephaestus ships. */
export interface ExampleText {
	key: string;
	type: LearningType;
	name: string;
	summary: string;
	icon?: string;
	color?: string;
	doneWhen?: string;
	minutes?: number;
	page?: string;
	pictures?: LearningPicture[];
	webAddress?: string;
	place?: LearningPlace;
	/** By key, in order. */
	helpedBy?: readonly string[];
}

const FIX_ORDER = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 76">
  <circle class="pv-fill-surface pv-stroke-ink" cx="12" cy="12" r="11.25" stroke-width="1.5"/>
  <text class="pv-fill-ink" x="12" y="17" font-size="15" text-anchor="middle">1</text>
  <path class="pv-stroke-muted" d="M32 12h176" fill="none" stroke-width="2"/>
  <path class="pv-fill-muted" d="M216 12l-8-5v10z"/>
  <circle class="pv-fill-surface pv-stroke-ink" cx="236" cy="12" r="11.25" stroke-width="1.5"/>
  <text class="pv-fill-ink" x="236" y="17" font-size="15" text-anchor="middle">2</text>
  <path class="pv-stroke-muted" d="M256 12h176" fill="none" stroke-width="2"/>
  <path class="pv-fill-muted" d="M440 12l-8-5v10z"/>
  <circle class="pv-fill-surface pv-stroke-ink" cx="460" cy="12" r="11.25" stroke-width="1.5"/>
  <text class="pv-fill-ink" x="460" y="17" font-size="15" text-anchor="middle">3</text>
  <text class="pv-fill-ink" x="0" y="48" font-size="16" font-weight="600">Write the test</text>
  <text class="pv-fill-muted" x="0" y="72" font-size="15">Shows the bug</text>
  <text class="pv-fill-ink" x="224" y="48" font-size="16" font-weight="600">Fix the code</text>
  <text class="pv-fill-muted" x="224" y="72" font-size="15">In the same change</text>
  <text class="pv-fill-ink" x="448" y="48" font-size="16" font-weight="600">Run the test again</text>
  <text class="pv-fill-muted" x="448" y="72" font-size="15">Confirms the fix</text>
</svg>`;

export const exampleTexts: readonly ExampleText[] = [
	{
		key: "testing-discipline",
		type: "COMPETENCY",
		name: "Testing your changes",
		summary:
			"Showing with tests that a change works, and making sure that someone notices when it stops working.",
		icon: "TestTube",
		color: "amber",
		helpedBy: [
			"choose-the-cases-that-would-find-a-mistake",
			"tell-what-a-passing-test-run-proves",
			"narrow-a-bug-down-to-its-cause",
			"find-why-a-test-fails-only-sometimes",
			"ships-tests-with-the-change",
			"keeps-the-test-suite-honest",
		],
	},
	{
		key: "robust-error-handling",
		type: "COMPETENCY",
		name: "Handling failure well",
		summary:
			"Expecting what can go wrong in a program, so that people can go on and someone who can help finds out why.",
		icon: "ShieldAlert",
		color: "rose",
		helpedBy: ["narrow-a-bug-down-to-its-cause", "a-package-changes-hands"],
	},
	{
		key: "communication",
		type: "COMPETENCY",
		name: "Communicating in the open",
		summary:
			"Asking, answering and sharing where things stand in shared channels, so that the team can help each other and go on.",
		icon: "MessageCircle",
		color: "violet",
		helpedBy: ["asks-answerable-questions", "gives-actionable-answers"],
	},
	{
		key: "choose-the-cases-that-would-find-a-mistake",
		type: "LEARNING_OUTCOME",
		name: "Choose the few cases that would find a mistake",
		summary: "You can’t test every value. A few at the limits find more than many from the middle.",
		helpedBy: [
			"list-five-inputs-before-you-test",
			"one-discount-three-tests",
			"choosing-test-cases",
			"how-we-tested-the-import",
		],
	},
	{
		key: "tell-what-a-passing-test-run-proves",
		type: "LEARNING_OUTCOME",
		name: "Tell what a passing test run proves and what it doesn’t",
		summary:
			"A green run is worth as much as the tests behind it. Then you know when you can rely on it, and where you have to look yourself.",
		helpedBy: [
			"break-your-code-and-watch-the-test",
			"ask-a-failing-test-what-it-protects",
			"ships-tests-with-the-change",
			"keeps-the-test-suite-honest",
			"what-is-mutation-testing",
		],
	},
	{
		key: "narrow-a-bug-down-to-its-cause",
		type: "LEARNING_OUTCOME",
		name: "Narrow a bug down to its cause",
		summary:
			"Each test of a guess makes the search smaller. At the end, you can explain the bug, and not only make it go away.",
		helpedBy: [
			"catch-the-bug-before-you-fix-it",
			"let-git-find-the-commit",
			"how-to-debug",
			"debugging-with-git",
		],
	},
	{
		key: "find-why-a-test-fails-only-sometimes",
		type: "LEARNING_OUTCOME",
		name: "Find out why a test fails only sometimes",
		summary:
			"Such a test has a cause like any other bug, such as time, order, or data that another test left behind.",
		helpedBy: ["corner-a-flaky-test", "eradicating-non-determinism-in-tests"],
	},
	{
		key: "list-five-inputs-before-you-test",
		type: "ACTIVITY",
		name: "List five inputs before you write a test",
		summary:
			"Collect awkward inputs for the code you’re changing, and test the one you’re least sure about.",
		doneWhen:
			"You have a test for a case that you hadn’t tried by hand, and you know what your code does with it.",
		minutes: 15,
		page: `1. Choose one function, form or command that you’re changing now.
2. Write down five inputs for it. Go through these: nothing, exactly at a limit, one step past it, far too many, not allowed.
3. Next to each, write what should happen. Don’t look at the code yet.
4. Mark the one you’re least sure about. Write a test for it first.
5. Run the test. If the result surprises you, decide which is right, your list or the code.

If you don’t know what should happen, you’ve found a question for your team or for the issue.
That’s worth as much as a test.`,
		helpedBy: ["ships-tests-with-the-change", "one-discount-three-tests", "choosing-test-cases"],
	},
	{
		key: "break-your-code-and-watch-the-test",
		type: "ACTIVITY",
		name: "Break your code and watch the test",
		summary: "Make your code wrong on purpose for a minute and see whether your test notices.",
		doneWhen: "Your test failed while the code was wrong, and its message told you what was wrong.",
		minutes: 10,
		page: `1. Pick a test that you added or changed in your current work. Run it and see it pass.
2. Find the line that the test is there for. Say out loud what will happen to the test if that line is wrong.
3. Make the line wrong: turn \`<\` into \`<=\`, remove a condition, or return an empty list.
4. Run the test again. Were you right?
5. If it still passes, look at what it checks. Make it check the result that someone would miss, and repeat step 4.
6. Undo your break and run the test one last time.

If you can’t find a line whose break the test notices, ask what the test is for.
Maybe another one covers the same thing already.

Do it again with your next test, and choose a different kind of break.`,
		helpedBy: ["ships-tests-with-the-change", "what-is-mutation-testing"],
	},
	{
		key: "ask-a-failing-test-what-it-protects",
		type: "ACTIVITY",
		name: "Ask a failing test what it protects",
		summary:
			"The next time your change makes a test fail, find out why someone wrote it before you touch it.",
		doneWhen:
			"You can say in one sentence what the test protects, and your change or its description shows what you decided.",
		minutes: 15,
		page: `1. When a test fails, leave it as it is for now. Finish this sentence: “This test makes sure that …”.
2. If the name and the code don’t tell you, look at its history. \`git log -p\` with the path of the file shows when it came and why.
3. Decide which one you have:
   - The code is wrong. Fix the code.
   - The behavior changed on purpose. Update the test, and keep it as strict as before.
   - The behavior is gone. Delete the test.
4. If you changed or deleted the test, put your sentence from step 1 and your reason into the description.

If you can’t finish the sentence, ask the person who wrote the test.`,
		helpedBy: ["keeps-the-test-suite-honest"],
	},
	{
		key: "catch-the-bug-before-you-fix-it",
		type: "ACTIVITY",
		name: "Catch the bug before you fix it",
		summary: "Write a test that fails because of a bug, and only then repair the code.",
		doneWhen:
			"The test failed with the same problem that was reported, and passes now that the bug is fixed.",
		minutes: 25,
		page: `1. Take the next bug on your list, even a small one. Repeat it by hand once.
2. Write a test with the same input and the result that people should get.
3. Run it. Read why it fails. It has to fail because of the bug, and not because of a typo or missing data.
4. Fix the code, and run the test again.
5. Commit the test together with the fix.

If the test passes straight away, the bug is somewhere else, or the input differs from the real one.
Compare it with what was reported before you go on.

If you already started on the fix, you can still do this. Take the fix out for a moment, run the test, then put it back.`,
		helpedBy: ["ships-tests-with-the-change", "how-to-debug"],
	},
	{
		key: "let-git-find-the-commit",
		type: "ACTIVITY",
		name: "Let Git find the commit",
		summary:
			"For a problem that wasn’t there before, let Git lead you to the change that brought it.",
		doneWhen: "Git named one commit, and you can explain how this change causes the problem.",
		minutes: 30,
		page: `1. Choose something that worked once and doesn’t now. Find a quick way to check it, such as one test.
2. Commit or put away your own changes first.
3. Run \`git bisect start\`, then \`git bisect bad\`.
4. Find an older commit where it still worked, and run \`git bisect good\` with its number.
5. Git checks out a commit in the middle. Do your check, and answer with \`git bisect good\` or \`git bisect bad\`.
6. Repeat until Git names one commit. Then run \`git bisect reset\` to go back.
7. Read that commit. Which line does it, and what was the author trying to do?

If a commit in the middle doesn’t build, run \`git bisect skip\`.

If you end at a huge commit, you know why small ones are worth the trouble.`,
		helpedBy: ["debugging-with-git"],
	},
	{
		key: "corner-a-flaky-test",
		type: "ACTIVITY",
		name: "Corner a test that fails only sometimes",
		summary:
			"Run it alone, then together with others, and let the difference lead you to the cause.",
		doneWhen:
			"You can make the test fail when you want to, or you know which of the usual causes you’ve ruled out.",
		minutes: 30,
		page: `1. Choose a test that someone has run a second time “because it does that”.
2. Run it alone, 20 times. Many test tools have an option to repeat a test.
3. Run it together with the tests around it. If your tool can change the order, try that too.
4. Compare:
   - It fails alone: look for time, random values, or a wait that’s too short.
   - It fails only with others: look for data that another test leaves behind.
   - It fails only on the build server: look for a slower machine, another time zone, or the network.
5. Change one suspect at a time, for example by setting a fixed time. Run it 20 times again.

If you don’t find it in half an hour, write what you ruled out into an issue.
The next person can start from there.`,
		helpedBy: ["keeps-the-test-suite-honest", "eradicating-non-determinism-in-tests"],
	},
	{
		key: "ships-tests-with-the-change",
		type: "PRACTICE",
		name: "Include tests with the change",
		summary:
			"When you add or change behavior, add a test in the same change that would fail if the behavior broke.",
		page: `## Why it helps

Today you know that it works, because you just tried it.
Next month someone changes a line nearby, and nobody tries it again.
A test does, every time.

It’s also the cheapest moment.
You have the cases in your head now. Later, you or someone else would have to work them out again.

## How to do it

1. Ask what would annoy someone if it stopped working. Start with a test for that.
2. Make the test use the code the way a caller would, and check the result.
3. Add the case that’s most likely to go wrong: empty, missing, not allowed.
4. Break the code on purpose for a moment. If the test still passes, it isn’t testing what you think.
5. For a bug, write the test first and watch it fail. Then fix the bug and watch it pass.

![Three steps for a bug fix follow in order. First you write the test, and it shows the bug. Then you fix the code in the same change. Last, you run the test again, and it confirms the fix.](fix-order.svg)

## An example

A change refuses sign-in for a wrong password.

**Runs the code, notices nothing**

\`\`\`ts
test("sign in", async () => {
  await signIn("ada", "wrong");
});
\`\`\`

**Notices when it breaks**

\`\`\`ts
test("rejects a wrong password", async () => {
  const result = await signIn("ada", "wrong");
  expect(result.status).toBe("rejected");
});
\`\`\`

The first test passes even if everybody gets in, because it never looks at the result.
The second fails on that day, and its name says what broke.

## When it fits

Use it when your change makes the program behave differently, or fixes a bug.
If the project has no tests yet, one small test is a good start.

Renaming, formatting and text changes don’t need new tests.
For a quick experiment that you’ll throw away, trying it by hand is enough.

## Learn more

- [Self-testing code](https://martinfowler.com/bliki/SelfTestingCode.html), Martin Fowler, 2014. What changes when you can trust your tests.
- [Testing overview](https://abseil.io/resources/swe-book/html/ch11.html), Software Engineering at Google, 2020. Why automated tests pay off, and what good ones look like.`,
		pictures: [{ fileName: "fix-order.svg", svg: FIX_ORDER }],
	},
	{
		key: "keeps-the-test-suite-honest",
		type: "PRACTICE",
		name: "Keep the test suite honest",
		summary:
			"When a test fails, find out why before you change, skip or delete it, and say why if it has to go.",
		page: `## Why it helps

A failing test tells you something.
If you switch it off, the build turns green and the problem is still there, now without an alarm.
Do that a few times and nobody trusts a green build anymore.

## How to do it

1. Ask what the test protects. Its name and its history usually tell.
2. Decide who’s right. If the code is wrong, fix the code.
3. If the behavior changed on purpose, update the test, and keep it as strict as before.
4. If the behavior is gone, delete the test and say so in the description.
5. If you have to skip it for now, write the reason next to it and open an issue.

A test that fails only sometimes is a problem of its own.
Look for the cause, such as timing or data from another test.

## An example

After a change, \`roundsToFullCents\` fails.

**Turns off the alarm**

\`\`\`java
@Disabled
@Test
void roundsToFullCents() { … }
\`\`\`

**Keeps it, or explains why not**

\`\`\`java
// The test stays as it was.
// The change had dropped the rounding, so that is fixed.
@Test
void roundsToFullCents() { … }
\`\`\`

> Or, in the description: “Removed \`roundsToFullCents\`. Prices are whole cents from the start now, so nothing gets rounded.”

In the first version, customers may see wrong prices, and nobody is told.
Both answers in the second are fine. What they share is that somebody found out why the test failed.

## When it fits

Use it whenever your change touches an existing test.

Moving, renaming or splitting a test is fine, as long as it still checks the same things.
A test that only repeats another one can go. Say which one stays.

## Learn more

- [Unit testing](https://abseil.io/resources/swe-book/html/ch12.html), Software Engineering at Google, 2020. When a change should touch existing tests, and when it shouldn’t.
- [Disabling tests](https://docs.junit.org/current/writing-tests/disabling-tests.html), JUnit. How to skip a test with a reason.
- [How disabled tests manifest in test maintainability challenges?](https://doi.org/10.1145/3468264.3468609), Kim and others, 2021. In 15 open-source Java projects, 41% of disabled tests never came back.`,
	},
	{
		key: "asks-answerable-questions",
		type: "PRACTICE",
		name: "Ask questions a teammate can answer",
		summary:
			"When you ask for help, say what you want to do, what you tried and what happened, so one reply can be enough.",
		page: `## Why it helps

The person who can help you is often in the middle of something else.
If they first have to ask what you mean, you both wait for the next free moment.
With the facts in front of them, they can start with the answer.

Writing it down helps you too.
Sometimes you find the answer while you explain the problem.

## How to do it

1. Start with your goal, and not only the step where you’re stuck. There may be an easier way to get there.
2. Say what you did and what happened. Copy the exact error as text, so others can search for it.
3. If it isn’t obvious, say what you expected instead.
4. Mention what you already tried. It saves your teammate from suggesting it.
5. End with the question you want answered.

Share the few lines of code or log that matter, and leave the rest out.
Check them for passwords and tokens first.

## An example

**Starts a guessing game**

> The deploy is broken again. Any ideas?

**Gets an answer**

> I’m trying to deploy \`main\` to staging. The job stops after 10 minutes with \`timed out waiting for the condition\`.
> Yesterday the same commit went through, and a retry today failed the same way.
> Which setting controls this timeout?

To answer the first message, a teammate has to ask which deploy, what happened and what you tried.
The second one already says so, in four sentences.
Even someone who doesn’t know the setting can see where to look next.

## When it fits

Use it when somebody would need background to help you: a problem, a decision or code they haven’t seen.

Keep it short when you share the background already. “Is the demo at 10?” is a complete question.
If something urgent is broken, say so right away and add the details as you find them.

## Learn more

- [How do I ask a good question?](https://stackoverflow.com/help/how-to-ask), Stack Overflow. How to introduce a problem and how much code to share.
- [How to report bugs effectively](https://www.chiark.greenend.org.uk/~sgtatham/bugs.html), Simon Tatham, 1999. Why “it doesn’t work” helps nobody, and what to write instead.`,
	},
	{
		key: "gives-actionable-answers",
		type: "PRACTICE",
		name: "Give answers people can act on",
		summary:
			"When you answer a question, give the next step, so that the person can go on without asking again.",
		page: `## Why it helps

Someone who asks is stuck right now.
“See the docs” leaves them just as stuck, and now they may not dare to ask again.
One concrete step gets them moving.

Good answers last, too.
The next person with the same question finds yours.

## How to do it

1. Read the question again and answer that one. Other advice can follow.
2. If you know the answer, give it straight away, then the explanation.
3. If it’s in a document, link the exact section and quote the line that matters.
4. If you don’t know, say so and name a next step: who knows, or where you’d look.
5. If you can’t answer without one more fact, ask for exactly that fact.

## An example

> Deploy times out after 10 minutes. Why?

**Still stuck**

> See the docs.

**Can go on**

> The new image is larger, so the first pull takes longer than the limit.
> Raise \`timeout\` in \`deploy.yml\` to 20 minutes. The second deploy will be fast again.

The second answer says why it happens, what to change and what to expect.
If it turns out to be wrong, the person can report back with something specific.

## When it fits

Use it when somebody needs an answer to go on.

If a person is learning and has time, a hint or a question can be worth more than the solution. Tell them that it’s a hint.
“I’ll look at it after lunch” is a good reply too, because it says when help will come.

## Learn more

- [How do I write a good answer?](https://stackoverflow.com/help/how-to-answer), Stack Overflow. Answer the question, and give context for every link.`,
	},
	{
		key: "one-discount-three-tests",
		type: "EXAMPLE",
		name: "One discount, three tests",
		summary:
			"See how three orders are enough to test a discount, and which mistake only one of them finds.",
		page: `A shop gives 10% off every order from €50.

\`\`\`ts
export function priceOf(total: number): number {
  return total >= 50 ? total * 0.9 : total;
}
\`\`\`

## Before you read on

Which orders would you test?
Write down three, and the price that you expect for each.

## One way to choose

| Order | Price | Why this one |
| --- | --- | --- |
| €100 | €90 | The normal case with a discount |
| €50 | €45 | Exactly at the limit |
| €49.99 | €49.99 | The last order without a discount |

Most people think of an order like €100 first.
The two orders at the limit are the ones that customers would write to you about.

## Does it work?

Break the code in three ways, and see which test notices.

| Break | €100 | €50 | €49.99 |
| --- | --- | --- | --- |
| \`>\` instead of \`>=\` | passes | **fails** | passes |
| \`40\` instead of \`50\` | passes | passes | **fails** |
| No discount at all | **fails** | **fails** | passes |

Look at the first row.
Without the order of exactly €50, nobody would notice that break.

## Your turn

- Which of the three tests could you leave out, and still notice all three breaks?
- What should happen with an order of €0, or with a negative one? Who would you ask?`,
	},
	{
		key: "choosing-test-cases",
		type: "GUIDE",
		name: "How to choose test cases",
		summary:
			"A course text from MIT with small exercises. Start at “Choosing test cases by partitioning” and go on to the part about boundaries.",
		webAddress: "https://web.mit.edu/6.102/www/sp25/classes/02-testing/",
	},
	{
		key: "what-is-mutation-testing",
		type: "GUIDE",
		name: "What is mutation testing?",
		summary:
			"Stryker explains how a tool can break your code in many small ways and show you which breaks no test noticed.",
		webAddress: "https://stryker-mutator.io/docs/",
	},
	{
		key: "how-to-debug",
		type: "GUIDE",
		name: "How to debug",
		summary:
			"A course text from MIT about finding a bug step by step. Repeat it, look at what you have, guess a cause, and test the guess.",
		webAddress: "https://web.mit.edu/6.031/www/sp22/classes/13-debugging/",
	},
	{
		key: "debugging-with-git",
		type: "GUIDE",
		name: "Debugging with Git",
		summary:
			"The chapter of the Pro Git book about finding who changed a line, and which commit broke something.",
		webAddress: "https://git-scm.com/book/en/v2/Git-Tools-Debugging-with-Git",
	},
	{
		key: "eradicating-non-determinism-in-tests",
		type: "GUIDE",
		name: "Eradicating non-determinism in tests",
		summary:
			"Martin Fowler goes through the usual causes of tests that fail only sometimes, and what helps against each. Jump to the one you suspect.",
		webAddress: "https://martinfowler.com/articles/nonDeterminism.html",
	},
	{
		key: "a-package-changes-hands",
		type: "CASE",
		name: "A package changes hands",
		summary:
			"In 2018, someone took over a popular package and added hidden code to it. The code was after digital money.",
		page: `## What happened

event-stream was a popular package for JavaScript.
Someone took over looking after it, by posing as a maintainer.

On September 9, this person released a version with a new dependency, flatmap-stream.
It contained hidden code that did nothing in almost every project.
It waited for one app, a wallet for Bitcoin named Copay.
When that app was built, the code became part of it. It was made to steal the keys of people with a large balance.

npm was told on November 26 and removed the packages.
By then, several versions of Copay had shipped with the code.

## Stop and think

- Which change could someone have seen in the lockfile in September?
- Why did tests and everyday use not show the problem?
- Who can release a new version of the packages that you use most?

## What you can take from it

You trust the people behind a package, and they can change.
A lockfile keeps the version the same until you decide to update.
A look at what an update brings along can show a new name that nobody asked for.

You can’t read everything.
Fewer packages mean fewer people whom you have to trust.

## Read more

[Details about the event-stream incident](https://blog.npmjs.org/post/180565383195/details-about-the-event-stream-incident), npm, 2018. How the code hid itself, step by step.`,
	},
	{
		key: "how-we-tested-the-import",
		type: "EXAMPLE",
		name: "How we tested the import",
		summary: "Look at the four files that the tests read. Each one is wrong in one way.",
		place: { itemId: "9f0c5a52-1f0e-4a5b-9a57-2f2b1f4f6a11", partType: null, partKey: null },
	},
];
