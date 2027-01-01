import { primitiveFile, primitiveDocs, patternDocs } from "./story-groups";

export const workflows = [
	{
		role: "Workspace member",
		tasks: [
			[
				"Understand practice feedback",
				[
					["Practices", "mentoring-conversations-feedback-practiceprofilepage--default"],
					["Evidence", "mentoring-conversations-feedback-practicedetaillevel--selected-check"],
					["Discuss a reply", "mentoring-conversations-conversationtimeline--reply-in-thread"],
				],
			],
			[
				"Secure an account",
				[
					["Passkeys", "accounts-account-settings-passkeysection--enrolled"],
					["Active sessions", "accounts-account-settings-sessionssection--default"],
					[
						"Sign out another device",
						"accounts-account-settings-sessionssection--sign-out-one-by-keyboard",
					],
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
					["Choose practices", "learning-adoption-admin-workspacepracticecatalog--populated"],
					["Assign a model", "ai-models-admin-workspace-llm-modelassignmentspage--default"],
					[
						"Review settings",
						"learning-adoption-admin-review-reviewsettingspage--automated-review",
					],
				],
			],
			[
				"Investigate a failed review",
				[
					["Reviews", "reviews-runs-admin-reviewspage--status-filter"],
					["Failure details", "reviews-runs-admin-reviewlevel--failed-in-preparation"],
					["Run history", "reviews-runs-admin-reviewlevel--many-runs"],
				],
			],
			[
				"Check a sync",
				[
					[
						"Stale data",
						"context-connections-admin-integrations-workspaceconnectionlist--errored-and-stale",
					],
					[
						"Job progress",
						"context-connections-admin-integrations-workspacesyncjobstable--expand-progress-detail",
					],
					[
						"Refresh failure",
						"context-connections-admin-integrations-workspacesyncjobstable--refresh-failed",
					],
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
					["Login providers", "accounts-signin-admin-loginproviderstable--default"],
					[
						"Disable a provider",
						"accounts-signin-admin-loginproviderstable--confirm-disable",
					],
					["Audit details", "platform-audit-admin-configaudittable--row-detail"],
				],
			],
			[
				"Inspect a data request",
				[
					["Find a person", "accounts-account-admin-adminuserstable--default"],
					["Preview data", "accounts-privacy-admin-instancepersondatapage--preview"],
					["Provider copies", "accounts-privacy-admin-instancepersondatapage--provider-copies"],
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
				href: "./?path=/docs/product-accounts-account-settings-settingsdialog--docs",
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
				href: "./?path=/docs/product-accounts-account-settings-sessionssection--docs",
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
				label: "Practice checks",
				href: "./?path=/docs/product-reviews-checks-summary-practicechecks--docs",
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
				href: "./?path=/docs/product-accounts-account-settings-timezonesetting--docs",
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
				href: "./?path=/docs/product-organizations-membership-admin-members-workspacememberstable--docs",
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
				href: "./?path=/docs/product-operations-installation-admin-instancereleasecard--docs",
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
				label: "Practices",
				href: "./?path=/docs/product-mentoring-conversations-feedback-practiceprofilepage--docs",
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
				href: "./?path=/docs/product-context-queries-workpage--docs",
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
				label: "Practice editor",
				href: "./?path=/docs/product-learning-material-admin-practicedefinitionform--docs",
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
				label: "Practice group",
				href: "./?path=/docs/product-mentoring-conversations-feedback-practicegroupdetaildrawer--docs",
			},
		],
	},
];
