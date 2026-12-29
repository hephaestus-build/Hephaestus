import { hasText } from "@/lib/text";

export function address(value?: string) {
	if (!hasText(value) || !URL.canParse(value)) {
		return;
	}
	const url = new URL(value);
	return url.protocol === "https:" && !url.username && !url.password ? url : undefined;
}
