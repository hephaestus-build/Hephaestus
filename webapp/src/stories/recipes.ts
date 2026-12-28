import { primitiveFile, primitiveDocs, patternDocs } from "./story-groups";

export const workflows = [
	{
		role: "Workspace member",
		tasks: [
			[
				"Understand practice feedback",
				[
					["Practice profile", "mentor-feedback-practiceprofilepage--default"],
					["Evidence", "mentor-feedback-practicedetaillevel--selected-observation"],
					["Discuss a reply", "mentor-conversation-conversationtimeline--reply-in-thread"],
				],
			],
			[
				"Secure an account",
				[
					["Passkeys", "accounts-settings-passkeysection--enrolled"],
					["Active sessions", "accounts-settings-sessionssection--default"],
					[
						"Sign out another device",
						"accounts-settings-sessionssection--sign-out-one-by-keyboard",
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
					["Choose practices", "practices-admin-practices-workspacepracticecatalog--populated"],
					["Assign a model", "ai-models-admin-workspace-llm-modelassignmentspage--default"],
					[
						"Review settings",
						"practices-admin-practices-review-reviewsettingspage--automated-review",
					],
				],
			],
			[
				"Investigate a failed review",
				[
					["Reviews", "reviews-admin-practice-reviews-reviewspage--status-filter"],
					["Failure details", "reviews-admin-practice-reviews-reviewlevel--processing-failed"],
					["Retry history", "reviews-admin-practice-reviews-tracelevel--scan-jobs-with-a-retry"],
				],
			],
			[
				"Check a sync",
				[
					[
						"Stale data",
						"connections-admin-integrations-workspaceintegrationoverviewcard--with-stale-resources",
					],
					[
						"Job progress",
						"connections-admin-integrations-workspacesyncjobstable--expand-progress-detail",
					],
					[
						"Refresh failure",
						"connections-admin-integrations-workspacesyncjobstable--refresh-failed",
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
					["Login providers", "accounts-admin-login-providers-loginproviderstable--default"],
					[
						"Disable a provider",
						"accounts-admin-login-providers-loginproviderstable--confirm-disable",
					],
					["Audit details", "operations-admin-audit-configaudittable--row-detail"],
				],
			],
			[
				"Inspect a data request",
				[
					["Find a person", "accounts-admin-users-adminuserstable--default"],
					["Preview data", "accounts-admin-privacy-instancepersondatapage--preview"],
					["Provider copies", "accounts-admin-privacy-instancepersondatapage--provider-copies"],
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
				href: "./?path=/docs/product-accounts-settings-settingspage--docs",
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
				href: "./?path=/docs/product-accounts-settings-sessionssection--docs",
			},
		],
	},
	{
		task: "Filter a list",
		reason: "Keep filters together. Reset returns focus to the group when the last filter clears.",
		links: [
			{ label: "Button", href: primitiveDocs(primitiveFile("Button")) },
			{ label: "Filter toolbar", href: patternDocs("results", "FilterToolbar") },
			{
				label: "Practice observations",
				href: "./?path=/docs/product-reviews-practice-profile-practiceobservations--docs",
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
				href: "./?path=/docs/product-accounts-settings-timezonesection--docs",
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
				label: "People by activity",
				href: "./?path=/docs/product-work-activity-activitypeopletable--docs",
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
				href: "./?path=/docs/product-operations-admin-instance-instancereleasecard--docs",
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
				label: "Practice profile",
				href: "./?path=/docs/product-mentor-feedback-practiceprofilepage--docs",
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
				label: "Workspace activity",
				href: "./?path=/docs/product-work-activity-workspaceactivitypage--docs",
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
				href: "./?path=/docs/product-practices-admin-practice-editor-practicedefinitionform--docs",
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
				href: "./?path=/docs/product-mentor-feedback-practicegroupdetaildrawer--docs",
			},
		],
	},
];
