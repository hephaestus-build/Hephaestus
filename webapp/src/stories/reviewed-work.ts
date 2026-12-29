import type { ReviewedWork } from "@/api/types.gen";

export const documentReview = {
	itemId: "4001",
	reviewId: "10000000-0000-4000-8000-000000003001",
	item: { id: "4001", kind: "docs.document", label: "Outline: reading on small screens" },
	attempts: 2,
	feedback: [
		{
			id: "20000000-0000-4000-8000-000000003001",
			destination: "PRACTICE_PAGE",
			deliveredAt: new Date("2026-10-12T10:05:00Z"),
		},
	],
	status: "COMPLETE",
	createdAt: new Date("2026-10-12T10:00:00Z"),
	results: [
		{
			id: "30000000-0000-4000-8000-000000020001",
			practice: "Explain why you chose the method",
			outcome: "MET",
		},
		{
			id: "30000000-0000-4000-8000-000000020002",
			practice: "Document the limits of the method",
			outcome: "COULD_NOT_DETERMINE",
		},
	],
} satisfies ReviewedWork;
export const documentAttempts = [
	documentReview,
	{
		...documentReview,
		reviewId: "10000000-0000-4000-8000-000000003000",
		createdAt: new Date("2026-10-10T09:00:00Z"),
		status: "FAILED",
		results: [],
		feedback: [],
	},
] satisfies ReviewedWork[];
export const reviewedWork = [
	{
		itemId: "4003",
		reviewId: "10000000-0000-4000-8000-000000003003",
		item: {
			id: "4003",
			kind: "scm.pull_request",
			label: "#226",
			container: "orbit-labs/telemetry-service",
			title: "Expire cached tenant lookups",
		},
		attempts: 1,
		status: "QUEUED",
		createdAt: new Date("2026-10-12T10:12:00Z"),
		results: [],
		feedback: [],
	},
	documentReview,
	{
		itemId: "4002",
		reviewId: "10000000-0000-4000-8000-000000003002",
		item: { id: "4002", kind: "docs.document", label: "Research plan for the pilot" },
		attempts: 1,
		status: "FAILED",
		createdAt: new Date("2026-10-11T08:13:00Z"),
		results: [],
		feedback: [],
	},
] satisfies ReviewedWork[];
