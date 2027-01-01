import { z } from "zod";
import { finishFigmaAccess } from "@/api/sdk.gen";
import { toast } from "@/lib/toast";

const destination = z.object({
	workspaceSlug: z.string().regex(/^[a-z0-9][a-z0-9-]{1,49}[a-z0-9]$/u),
	connectionId: z.int().positive(),
});
const key = (state: string) => `figma-access:${state}`;

export function authorizeAccess(url: string, path: z.infer<typeof destination>) {
	const target = new URL(url);
	const state = z.uuid().parse(target.searchParams.get("state"));
	if (
		target.origin !== "https://www.figma.com" ||
		target.pathname !== "/oauth" ||
		target.username ||
		target.password
	) {
		throw new Error("Invalid Figma authorization address.");
	}
	sessionStorage.setItem(key(state), JSON.stringify(destination.parse(path)));
	window.location.assign(target.href);
}

export function takeDestination(state: string | null) {
	if (state === null || !z.uuid().safeParse(state).success) {
		return;
	}
	let value: unknown;
	try {
		const saved = sessionStorage.getItem(key(state));
		sessionStorage.removeItem(key(state));
		if (saved === null) {
			return;
		}
		value = JSON.parse(saved);
	} catch {
		return;
	}
	return destination.safeParse(value).data;
}

export async function finishAccess(params: URLSearchParams) {
	const state = params.get("state");
	const code = params.get("code");
	const path = takeDestination(state);
	if (!path || state === null) {
		toast.error("Start the Figma access check again from Work.");
		return;
	}
	try {
		if (code === null || code.length === 0 || code.length > 4096) {
			throw new Error("Missing Figma authorization.");
		}
		await finishFigmaAccess({ path, body: { state, code }, throwOnError: true });
		toast.success("Figma authorized. Paste a file link to confirm your access.");
	} catch {
		toast.error("Couldn’t verify your linked Figma account. Start the access check again.");
	}
	return path.workspaceSlug;
}
