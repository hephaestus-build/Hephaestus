import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Reads the changed code. A question about one file is asked for each file, the others once for the whole change. */
export default {
	name: "Changed code",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "new_version"],
	},
	reads: [
		{ partType: "changed_file", required: true },
		{ partType: "text", required: false },
	],
	criteria: [
		{
			key: "functions-readable",
			question: "Is the largest function that it writes easy to follow?",
			expectation:
				"The function does one job that one can name, and its main path is easy to follow.",
			appliesWhen:
				"The change adds a function to this file or rewrites most of one. A line or two changed in a function that was there do not count, however short it is. A file that a tool made does not count.",
			instructions:
				"Take the largest such function. Try to say in one short phrase what it does. There is no right number of lines: a long function that does one thing step by step can be clearer than eight tiny ones.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "keeps-functions-small-and-single-purpose" }],
			form: "RUBRIC",
			options: [
				{
					key: "several_jobs",
					label: "Several jobs",
					description: "It does things that each have a good name of their own.",
					example: "report() reads a file, adds up the amounts and prints a page",
					interpretation: "NOT_MET",
				},
				{
					key: "buried",
					label: "One job, but hard to follow",
					description: "It does one job, but special cases or nesting hide the main path.",
					example: "The order is saved four conditions deep",
					interpretation: "PARTLY_MET",
				},
				{
					key: "one_job",
					label: "One job, easy to follow",
					description: "One can name its job and follow it from top to bottom.",
					example: "report() calls read_rows, then render_report",
					interpretation: "MET",
				},
			],
		},
		{
			key: "comments-explain-why",
			question: "Do the new comments say what the code cannot?",
			expectation: "The new comments tell what the code cannot show, and none repeats the code.",
			appliesWhen:
				"The change adds comments to this file. A license header, text that a tool needs and code in comments do not count. A file that a tool made does not count.",
			instructions:
				"A reason, a limit, a decision or how to call something is what the code cannot show. Do not ask for comments that are not there.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [
				{ kind: "PRACTICE", practice: "leaves-the-code-clean-with-intent-revealing-comments" },
			],
			form: "RUBRIC",
			options: [
				{
					key: "repeats",
					label: "All repeat the code",
					description: "Each new comment says what the line below it says.",
					example: "// sleep for 250 ms",
					interpretation: "NOT_MET",
				},
				{
					key: "mixed",
					label: "Some tell, some repeat",
					description: "At least one tells something new, and at least one repeats the code.",
					example: "One line gives the limit of the API, another says “increment i”.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "tells",
					label: "They tell something new",
					description: "Each new comment says something that one cannot read in the code.",
					example: "// The API allows 5 requests per second. This stays just under it.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "no-leftovers",
			question: "Is it free of what was only needed while working?",
			expectation: "Nothing that was only needed while working is left in the code.",
			appliesWhen:
				"The change adds or alters code in this file. A file that a tool made does not count.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. Look for code in comments, breakpoints and notes to oneself. Work that is left to do is fine when the comment names its issue. Output through print belongs to another question and does not count here.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [
				{ kind: "PRACTICE", practice: "leaves-the-code-clean-with-intent-revealing-comments" },
			],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "Something is left that only its author needed.",
					example: "// await sleep(1000);",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Nothing of that kind is left.",
					example: "// TODO(#482): load the orders in pages",
					interpretation: "MET",
				},
			],
		},
		{
			key: "logger-used",
			question: "Does it report through the logger?",
			expectation: "The app reports only through the logger of the project.",
			appliesWhen:
				"The change adds a message that an app or a service writes while it runs. A command-line tool, a small script and a test do not count.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. Look at what the code around it uses as its logger. Output that is the result of a program is no report.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "logs-through-the-platform-logger" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "A message goes to the console or to a print.",
					example: "console.log(user) in a service",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Every message goes through the logger.",
					example: 'logger.exception("Could not save order %s", order.id)',
					interpretation: "MET",
				},
			],
		},
		{
			key: "no-chosen-crash",
			question: "Does the program survive an ordinary failure?",
			expectation:
				"Nothing that a person, a network, a file or a database does can stop the program.",
			appliesWhen:
				"The change adds an operator or a call that can stop the program, such as “!” and “try!” in Swift, “unwrap()” in Rust, “!!” in Kotlin or “panic” in Go. A test does not count.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. Ask where the value comes from. A crash is fine for a mistake in the program itself, for a server that starts without its configuration, and for a fixed value that one can see is valid.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "avoids-unsafe-panics-and-chosen-crashes" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "Something from outside can make it stop.",
					example: "Int(ageText)! on what somebody typed",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Only a mistake in the program could stop it.",
					example: 'URL(string: "https://example.com")!',
					interpretation: "MET",
				},
			],
		},
		{
			key: "rule-in-one-place",
			question: "Is each rule written once?",
			expectation: "Every rule that the change adds or touches is written in one place.",
			appliesWhen:
				"The change adds or alters a rule of the program, such as a calculation, a limit or a condition.",
			instructions:
				"Ask whether two places would have to change together. Code that only looks alike may stay apart. Search for the rule outside the change as well. Quote both places. When the change is read in several parts, collect what each part shows and answer at the end, because the places can lie in different parts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "removes-duplication-instead-of-copy-pasting" }],
			form: "RUBRIC",
			options: [
				{
					key: "far_apart",
					label: "Repeated in distant places",
					description: "The same rule is written in places where one is easily forgotten.",
					example: "The tax is computed in checkout.ts and in invoice.ts",
					interpretation: "NOT_MET",
				},
				{
					key: "close_by",
					label: "Repeated close by",
					description: "The same rule is written twice in one file or one function.",
					example: "The same limit in two conditions next to each other",
					interpretation: "NOT_MET",
				},
				{
					key: "once",
					label: "Written once",
					description: "Each rule has one place, and the others use it.",
					example: "taxOf() is called by the checkout and the invoice",
					interpretation: "MET",
				},
			],
		},
		{
			key: "failure-visible",
			question: "Who learns of a failure?",
			expectation:
				"The code deals with a failure or says why it does not matter, or someone who can act finds out.",
			appliesWhen:
				"The changed code calls something that can fail, such as a network, a file, a database or a parser. Work that was canceled on purpose and “nothing found” are no failures.",
			instructions:
				"Look for the quiet forms: an empty catch, “try?” in Swift, “_” in place of an error in Go, a promise that nothing waits for. Follow an error that is passed on to its caller before you judge. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "handles-errors-instead-of-swallowing-them" }],
			form: "RUBRIC",
			options: [
				{
					key: "nobody",
					label: "Nobody",
					description: "The failure disappears.",
					example: "catch {} around the upload",
					interpretation: "NOT_MET",
				},
				{
					key: "too_little",
					label: "Recorded, but too little",
					description: "There is a trace of it, but nobody can find the cause with it.",
					example: 'log("failed")',
					interpretation: "NOT_MET",
				},
				{
					key: "said_harmless",
					label: "It says why it does not matter",
					description: "The code lets it pass and gives the reason.",
					example: "// The file may already be gone.",
					interpretation: "MET",
				},
				{
					key: "reaches_someone",
					label: "Someone who can act",
					description: "The caller, the person or the log gets what is needed to act.",
					example: 'log.error("Could not save the profile", { profileId, error })',
					interpretation: "MET",
				},
				{
					key: "recovers",
					label: "The code deals with it",
					description: "It recovers, for example with a second try or a sensible default.",
					example: "A second try after a timeout",
					interpretation: "MET",
				},
			],
		},
		{
			key: "bad-case-handled",
			question: "Is it decided what happens with a bad value?",
			expectation: "The code expects bad values from outside, and leaves no likely case open.",
			appliesWhen:
				"A value enters the changed code from a person, a file, a network, a setting or the code of another team.",
			instructions:
				"Think of nothing, zero, one, too many and the wrong kind. Count only what is likely here. A case that the types or an earlier check rule out is decided, so look for that check first. With several values, take the one that is handled worst. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "validates-inputs-and-edge-cases-at-the-boundary" }],
			form: "RUBRIC",
			options: [
				{
					key: "only_good",
					label: "Expects only good values",
					description: "The code works until a value is missing, empty or out of range.",
					example: "items[0] of a response",
					interpretation: "NOT_MET",
				},
				{
					key: "one_left_open",
					label: "Handles a bad case, but a likely one is open",
					description: "At least one bad case is decided, and another that will happen is not.",
					example: "An empty list is handled, a missing one is not",
					interpretation: "PARTLY_MET",
				},
				{
					key: "decided",
					label: "Decided",
					description: "For each likely bad case one can read what happens.",
					example: "if not ratings: return None",
					interpretation: "MET",
				},
			],
		},
		{
			key: "input-made-safe",
			question: "Does outside input stay data?",
			expectation: "Outside input is passed in a way that it stays data in exactly this place.",
			appliesWhen:
				"In the changed code, a value that the author did not write goes into a query, a page, a command or a file path. Data from the own database counts as well.",
			instructions:
				"Safe ways are a parameter in a query, the escaping of the framework in a page, a list of arguments without a shell, a path that is checked after it was resolved, and a choice from a fixed list. What is safe in a page is not safe in a query. Follow the value to where it came from. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "validates-and-escapes-untrusted-input" }],
			form: "RUBRIC",
			options: [
				{
					key: "raw",
					label: "Goes in as it is",
					description: "The value becomes part of the query, page, command or path unchanged.",
					example: '"SELECT * FROM users WHERE name = \'" + name + "\'"',
					interpretation: "NOT_MET",
				},
				{
					key: "only_checked",
					label: "Only checked or cleaned before",
					description: "Something narrows the value, but it could still be read as more than data.",
					example: "The length is checked, then the value is glued into the query",
					interpretation: "NOT_MET",
				},
				{
					key: "safe_here",
					label: "Safe for this place",
					description: "The value cannot become anything else than data here.",
					example: 'db.query("… WHERE name = ?", [name])',
					interpretation: "MET",
				},
			],
		},
		{
			key: "access-width",
			question: "Is access as narrow as its need?",
			expectation: "Access is no wider than a need that the code or the text shows.",
			appliesWhen:
				"The change alters who or what can reach something, or a protection: permissions, keys, origins, file rights, certificate checks or error details in production.",
			instructions:
				"Say what gets access to what, and what needs it. Compare the two. Open can be right, such as a public list of holidays. “The browser blocked it” is no need. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [
				{ kind: "PRACTICE", practice: "avoids-insecure-defaults-and-over-broad-permissions" },
			],
			form: "CATEGORY",
			options: [
				{
					key: "narrower",
					label: "Gets narrower",
					description: "Less can be reached than before.",
					example: "The token may now read one folder only",
					interpretation: "MET",
				},
				{
					key: "fits",
					label: "Fits the need",
					description: "It opens what is needed and no more.",
					example: 'origin: "https://app.test" for the page that calls the API',
					interpretation: "MET",
				},
				{
					key: "wider_than_need",
					label: "Wider than the need",
					description: "A need is shown, but less access would serve it.",
					example: 'origin: "*", although only one page calls the API',
					interpretation: "NOT_MET",
				},
				{
					key: "no_need_shown",
					label: "Wider, and no need shown",
					description: "It opens more, and neither the code nor the text says what for.",
					example: "The job gets write access to everything",
					interpretation: "NOT_MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
