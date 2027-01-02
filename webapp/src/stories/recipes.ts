import { primitiveFile, primitiveDocs, patternDocs } from "./story-groups";

export const workflows = [
	{
		role: "Workspace member",
		tasks: [
			[
				"Understand practice feedback",
				[
					["Profile", "profile-insights-profilepage--default"],
					["Review", "reviews-history-myreviewspage--completed"],
					["Discuss a reply", "mentoring-sessions-conversationtimeline--reply-in-thread"],
				],
			],
			[
				"Secure an account",
				[
					["Passkeys", "accounts-signin-passkeysection--enrolled"],
					["Active sessions", "accounts-signin-sessionssection--default"],
					["Sign out another device", "accounts-signin-sessionssection--sign-out-one-by-keyboard"],
				],
			],
		],
	},
	{
		role: "Workspace admin",
		tasks: [
			[
				"Set up practice reviews",
				[
					["Take an entry from the catalog", "learning-entry-takefromcatalogpage--default"],
					["Assign a model", "ai-models-assignments-modelassignmentspage--default"],
					["Review settings", "reviews-triggers-reviewsettingspage--automated-review"],
				],
			],
			[
				"Investigate a failed review",
				[
					["Reviews", "reviews-history-lists-reviewspage--status-filter"],
					["Failure details", "reviews-history-detail-reviewlevel--failed-in-preparation"],
					["Run history", "reviews-history-detail-reviewlevel--many-runs"],
				],
			],
			[
				"Check a sync",
				[
					["Stale data", "context-connections-workspaceconnectionlist--errored-and-stale"],
					["Job progress", "context-connections-workspacesyncjobstable--expand-progress-detail"],
					["Refresh failure", "context-connections-workspacesyncjobstable--refresh-failed"],
				],
			],
		],
	},
	{
		role: "Instance admin",
		tasks: [
			[
				"Review sign-in access",
				[
					["Login providers", "accounts-signin-loginproviderstable--default"],
					["Disable a provider", "accounts-signin-loginproviderstable--confirm-disable"],
					["Audit details", "accounts-audit-configaudittable--row-detail"],
				],
			],
			[
				"Inspect a data request",
				[
					["Find a person", "accounts-signin-adminuserstable--default"],
					["Preview data", "accounts-privacy-instancepersondatapage--preview"],
					["Provider copies", "accounts-privacy-instancepersondatapage--provider-copies"],
				],
			],
		],
	},
] as const;

/** Compare a control with a shared pattern and a screen that uses the pattern. */
export const recipes = [
	{
		task: "Navigate a page",
		reason:
			"Keep section links next to wide pages. A menu takes their place when the same panel gets narrow.",
		links: [
			{ label: "Section Index", href: primitiveDocs(primitiveFile("Section Index")) },
			{ label: "Settings sections", href: patternDocs("page", "SettingsSections") },
			{
				label: "Account settings",
				href: "./?path=/docs/app-settings-settingsdialog--docs",
			},
		],
	},
	{
		task: "Confirm a change",
		reason:
			"Use the shared dialog when the page reports the outcome. Compose the parts for a form that stays open after an error.",
		links: [
			{ label: "Alert Dialog", href: primitiveDocs(primitiveFile("Alert Dialog")) },
			{ label: "Confirm dialog", href: patternDocs("forms", "ConfirmDialog") },
			{
				label: "Active sessions",
				href: "./?path=/docs/modules-accounts-signin-sessionssection--docs",
			},
		],
	},
	{
		task: "Filter a list",
		reason: "Keep filters together. Clear returns focus to the group when the last filter leaves.",
		links: [
			{ label: "Button", href: primitiveDocs(primitiveFile("Button")) },
			{ label: "Filter toolbar", href: patternDocs("results", "FilterToolbar") },
			{
				label: "Reviews",
				href: "./?path=/docs/modules-reviews-history-lists-reviewspage--docs",
			},
		],
	},
	{
		task: "Search by name",
		reason:
			"Use a searchable select for a fixed set of values. Match words such as “New York” against the stored time zone ID.",
		links: [
			{ label: "Select Search", href: primitiveDocs(primitiveFile("Select Search")) },
			{ label: "Time zone select", href: patternDocs("forms", "TimeZoneSelect") },
			{
				label: "Time zone setting",
				href: "./?path=/docs/modules-accounts-account-timezonesetting--docs",
			},
		],
	},
	{
		task: "Compare rows",
		reason:
			"Table supplies sort controls and placeholders. DataTableHeader and DataTableCells render the TanStack row model.",
		links: [
			{ label: "Table", href: primitiveDocs(primitiveFile("Table")) },
			{ label: "TanStack table", href: patternDocs("results", "DataTableHeader") },
			{
				label: "Workspace members",
				href: "./?path=/docs/modules-organizations-membership-workspacememberstable--docs",
			},
		],
	},
	{
		task: "Explain a status",
		reason: "Keep the label, tone and icon in the same status definition.",
		links: [
			{ label: "Badge", href: primitiveDocs(primitiveFile("Badge")) },
			{ label: "Status badge", href: patternDocs("status", "StatusBadge") },
			{
				label: "Instance release",
				href: "./?path=/docs/modules-operations-releases-instancereleasecard--docs",
			},
		],
	},
	{
		task: "Show an empty result",
		reason:
			"Use the shared layout for an icon, a title and an optional next step. Compose Empty for custom content.",
		links: [
			{ label: "Empty", href: primitiveDocs(primitiveFile("Empty")) },
			{ label: "Empty state", href: patternDocs("status", "EmptyState") },
			{
				label: "My reviews",
				href: "./?path=/docs/modules-reviews-history-myreviewspage--docs",
			},
		],
	},
	{
		task: "Recover from an error",
		reason: "Offer a retry for a failed request. Keep the last result visible if a refresh fails.",
		links: [
			{ label: "Alert", href: primitiveDocs(primitiveFile("Alert")) },
			{ label: "Query error", href: patternDocs("status", "QueryErrorAlert") },
			{
				label: "Work",
				href: "./?path=/docs/modules-context-queries-work-workpage--docs",
			},
		],
	},
	{
		task: "Link to documentation",
		reason:
			"DocLink selects the guide for the installed release. Use InlineLink for ordinary destinations and in-page actions.",
		links: [
			{ label: "Inline Link", href: primitiveDocs(primitiveFile("Inline Link")) },
			{ label: "Documentation link", href: patternDocs("details", "DocLink") },
			{
				label: "Model assignments",
				href: "./?path=/docs/modules-ai-models-assignments-modelassignmentspage--docs",
			},
		],
	},
	{
		task: "Inspect related records",
		reason:
			"Keep the path back to the original record when opening related items. Use a single drawer for one detail view.",
		links: [
			{ label: "Drawer", href: primitiveDocs(primitiveFile("Drawer")) },
			{ label: "Detail drawers", href: patternDocs("details", "DetailDrawerStack") },
			{
				label: "Review details",
				href: "./?path=/docs/modules-reviews-history-detail-reviewlevel--docs",
			},
		],
	},
];
