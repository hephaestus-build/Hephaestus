import { problemIsRetryable } from "@/lib/problem-detail";

export function isRefusal(error: unknown): boolean {
	return !problemIsRetryable(error);
}
