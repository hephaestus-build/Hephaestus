/** Task order and names in the library. The story gate checks these against the UI files. */
export const groups = [
	{
		name: "Actions",
		hint: "Run a command or change a mode.",
		parts: [
			"Button",
			"Button Group",
			"Copy Button",
			"Toolbar",
			"Dropdown Menu",
			"Toggle",
			"Toggle Group",
		],
	},
	{
		name: "Fields",
		hint: "Label a control, enter text, or check a value.",
		parts: [
			"Field",
			"Label",
			"Input",
			"Input Group",
			"Textarea",
			"Number Input",
			"Password Input",
			"Date Input",
			"Time Input",
			"Calendar",
		],
	},
	{
		name: "Choices",
		hint: "Compare options or apply a setting.",
		parts: ["Checkbox", "Radio Group", "Switch", "Segmented Control", "Slider"],
	},
	{
		name: "Search and selection",
		hint: "Find a match, or choose from a list.",
		parts: ["Autocomplete", "Select", "Select Search", "Listbox", "Command"],
	},
	{
		name: "Overlays",
		hint: "Ask for a decision or show details in context.",
		parts: [
			"Dialog",
			"Alert Dialog",
			"Drawer",
			"Sheet",
			"Popover",
			"Tooltip",
			"Hover Card",
			"Popup Motion",
		],
	},
	{
		name: "Navigation",
		hint: "Move between pages and sections.",
		parts: [
			"Tabs",
			"Sidebar",
			"Breadcrumb",
			"Current List",
			"Inline Link",
			"Section Index",
			"Pagination",
			"Tree",
		],
	},
	{
		name: "Disclosure and layout",
		hint: "Reveal details, or scroll long content.",
		parts: ["Accordion", "Collapsible", "Scroll Area"],
	},
	{
		name: "Status and progress",
		hint: "Show progress, a problem, or an outcome.",
		parts: ["Alert", "Toast Host", "Empty", "Loading Region", "Skeleton", "Spinner", "Progress"],
	},
	{
		name: "Time and metrics",
		hint: "Inspect a trace, compare durations, or read a trend.",
		parts: ["Waterfall", "Timeline", "Chart", "Meter"],
	},
	{
		name: "Data and content",
		hint: "Compare records or read the details of one subject.",
		parts: [
			"Table",
			"Description List",
			"Card",
			"Item",
			"Badge",
			"Avatar",
			"Marker",
			"Separator",
			"Code Block",
			"Kbd",
		],
	},
	{
		name: "Messages",
		hint: "Read a message or follow a thread.",
		parts: ["Message", "Bubble", "Message Scroller"],
	},
] as const;

export function primitiveId(part: string) {
	return part === "Toast Host" ? "toasthost" : part.toLowerCase().replaceAll(" ", "-");
}
