import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Reads the Swift code of screens. It applies only where a change touches it. */
export default {
	name: "iOS screens",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "new_version"],
	},
	reads: [
		{ partType: "changed_file", required: true, extensions: [".swift", ".plist", ".pbxproj"] },
		{ partType: "text", required: false },
	],
	criteria: [
		{
			key: "view-in-preview",
			question: "Can one see the new view without running the app?",
			expectation:
				"A preview shows the new view with typical data, and in each state that looks different.",
			appliesWhen: "The change adds a SwiftUI view to this file that draws something.",
			instructions:
				"A preview of a view around it counts when it shows this one, so look for it in the other files. Typical data looks real: names of different lengths, a price, a date. With several new views, the weakest decides.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "ships-a-preview-with-each-new-view" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_preview",
					label: "No preview",
					description: "No preview shows the view.",
					example: "A new ReceiptList and no #Preview",
					interpretation: "NOT_MET",
				},
				{
					key: "no_typical_data",
					label: "Without typical data",
					description: "A preview is there, but one cannot see what people will see.",
					example: "ReceiptList(receipts: [])",
					interpretation: "NOT_MET",
				},
				{
					key: "state_missing",
					label: "Typical data, but a state is missing",
					description:
						"One sees the usual case, but not a state that looks different, such as empty or failed.",
					example: "Two receipts, and no preview of the empty list",
					interpretation: "PARTLY_MET",
				},
				{
					key: "complete",
					label: "Typical data and its states",
					description: "One sees the usual case and each state that looks different.",
					example: '#Preview("Two receipts") and #Preview("Empty")',
					interpretation: "MET",
				},
			],
		},
		{
			key: "view-without-io",
			question: "Do the views leave loading and saving to a model?",
			expectation: "The views leave loading, decoding and saving to a model or a service.",
			appliesWhen:
				"The change adds or alters a SwiftUI view in this file that shows loaded data or saves something.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. Starting the work from the view with one call to a model is fine. @Query, @FetchRequest, @AppStorage and @SceneStorage are made for views and are fine.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "keeps-views-free-of-networking-and-persistence" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "A view does the loading, decoding or saving itself.",
					example: "URLSession.shared.data(from: url) inside .task",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "The view calls a model or only shows what it gets.",
					example: ".task { await model.load() }",
					interpretation: "MET",
				},
			],
		},
		{
			key: "named-for-screen-reader",
			question: "Does a screen reader say what things are?",
			expectation:
				"A screen reader names every control and every image that tells something, and skips decoration.",
			appliesWhen: "The change adds a control or an image to a view in this file.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. A Text and a button with words already have a name. A button that shows only an icon needs one. An image that only decorates is hidden from the screen reader.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "makes-ui-accessible-by-default" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "A control or an image has no name that helps, or decoration is read aloud.",
					example: "A button with a trash icon and no label",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description:
						"Each one has a name that says what it does or shows, and decoration is hidden.",
					example: '.accessibilityLabel("Share")',
					interpretation: "MET",
				},
			],
		},
		{
			key: "text-grows",
			question: "Does text grow with the chosen size?",
			expectation: "All text grows with the size that the person chose, and nothing cuts it off.",
			appliesWhen: "The change adds or styles text in a view in this file.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. Text styles grow. A fixed font size does not, unless it is scaled. A fixed height around text cuts it off.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "makes-ui-accessible-by-default" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "A text has a fixed size, or something around it leaves no room.",
					example: ".font(.system(size: 12))",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Each text uses a style that grows and has room.",
					example: ".font(.body)",
					interpretation: "MET",
				},
			],
		},
		{
			key: "colors-adapt",
			question: "Do the colors work in light and dark?",
			expectation: "Everything stays readable in light and in dark appearance.",
			appliesWhen: "The change sets a color in a view in this file.",
			instructions:
				"Judge only the lines that the change adds or alters. With several places in the file, the weakest decides. Colors with a role adapt. A color of the app adapts when the asset catalog gives it a value for dark, and if that is not visible the question stays open. A fixed color is right when it belongs to the content or when text and background are both fixed.",
			subject: "changed_file",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "uses-adaptive-colors-for-every-appearance" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "Something cannot be read in one of the two.",
					example: ".foregroundStyle(.black) on the system background",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Each color adapts together with what is behind it, or both are fixed.",
					example: ".foregroundStyle(.primary)",
					interpretation: "MET",
				},
			],
		},
		{
			key: "one-owner",
			question: "Does each value have one owner?",
			expectation:
				"Every changing value is kept in one place, and the other views get it from there.",
			appliesWhen: "The change adds a value to SwiftUI code that changes while the screen is open.",
			instructions:
				"Look for two views that each keep their own copy, and for a stored value that one could calculate from another. A value that only one view cares about stays there. When the change is read in several parts, collect what each part shows and answer at the end, because the places can lie in different parts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "owns-state-at-the-right-level" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "The same value is kept in two places.",
					example: "The list and the badge each create a Cart()",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "One view or model keeps it, and the others get it passed.",
					example: "CartView creates the cart and passes it to both",
					interpretation: "MET",
				},
			],
		},
		{
			key: "task-ends-with-owner",
			question: "Does work end when nobody needs it?",
			expectation: "Work that only the screen needs ends when the screen closes.",
			appliesWhen: "The change starts asynchronous work from a SwiftUI view or its model.",
			instructions:
				"Ask for each piece of work whether it should go on when the screen closes: a save should, a search should not. Work in .task ends with the view. A Task created in onAppear does not, unless something cancels it. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "uses-structured-concurrency-safely" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "Work goes on although nobody waits for it anymore.",
					example: ".onAppear { Task { await model.load(item) } }",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "It ends with the screen, or it is right that it goes on.",
					example: ".task { await model.load(item) }",
					interpretation: "MET",
				},
			],
		},
		{
			key: "ui-on-main-actor",
			question: "Does the screen change only on the main actor?",
			expectation: "What the screen shows changes only on the main actor.",
			appliesWhen: "In the changed Swift code, asynchronous work alters a value that a view shows.",
			instructions:
				"Look where the value is set. A model marked @MainActor, a view and MainActor.run are on it. If the project makes the main actor the default and that is not visible, the question stays open. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "uses-structured-concurrency-safely" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "A value that a view shows is set somewhere else.",
					example: "A detached task sets model.items",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Each such value is set on the main actor.",
					example: "@MainActor @Observable final class SearchModel",
					interpretation: "MET",
				},
			],
		},
		{
			key: "permission-explained",
			question: "Does the text say what the app does with the access?",
			expectation: "The permission text says what the app really does with the access.",
			appliesWhen:
				"The change adds an access that iOS asks the person about and that needs a text, or alters that text. Notifications need none.",
			instructions:
				"Find the text in Info.plist or in the settings of the project, then the code that uses the access. Compare the two.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "declares-permissions-truthfully-at-point-of-use" }],
			form: "RUBRIC",
			options: [
				{
					key: "missing",
					label: "Missing or a placeholder",
					description: "There is no text, or one that says nothing.",
					example: "TODO",
					interpretation: "NOT_MET",
				},
				{
					key: "untrue",
					label: "Says something else than the code does",
					description:
						"The text names a use that one does not find, or leaves out one that one finds.",
					example: "“To scan receipts”, and the code uploads every photo",
					interpretation: "NOT_MET",
				},
				{
					key: "vague",
					label: "Vague",
					description: "It says that access is needed, but not what for.",
					example: "Camera access is needed.",
					interpretation: "NOT_MET",
				},
				{
					key: "says_it",
					label: "Says it",
					description: "One reads what the app does with it, and the code does that.",
					example: "To scan your receipt and fill in the amount.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "asked-when-needed",
			question: "Does it ask at the right moment?",
			expectation: "The app asks at the moment when the person uses what needs the access.",
			appliesWhen: "The change adds code that makes iOS ask the person for an access.",
			instructions:
				"Follow the call back to what starts it. A question at the start is right when the whole app is about the access, such as a map that opens at your position.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "declares-permissions-truthfully-at-point-of-use" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "The question comes before the person does anything that needs it.",
					example: "The camera is asked for when the app starts",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "The question follows from what the person just did.",
					example: "The camera is asked for after a tap on “Scan a receipt”",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
