import { toast } from "@/lib/toast";

const COPY_FAILED = "We could not copy that to the clipboard. Try again.";

/**
 * A refused write — a denied permission, an unfocused document — is the reader's to hear about;
 * `copied` is announced only once the write has landed.
 */
export function copyToClipboard(content: string, copied?: string): void {
	navigator.clipboard
		.writeText(content)
		.then(() => {
			if (copied !== undefined) {
				toast.success(copied);
			}
		})
		.catch(() => {
			toast.error(COPY_FAILED);
		});
}

/** One piece of content in two formats: plain text (which may be Markdown) and HTML. */
export interface RichText {
	text: string;
	html: string;
}

/**
 * Copies plain text and HTML together, so a rich editor pastes a formatted list and a plain field
 * pastes the text. Where the rich write is unsupported or refused, the plain text is written instead.
 * Tells the reader how it went, and resolves to whether it was copied.
 */
export async function copyRichText({ text, html }: RichText, copied: string): Promise<boolean> {
	try {
		try {
			await navigator.clipboard.write([
				new ClipboardItem({
					"text/plain": new Blob([text], { type: "text/plain" }),
					"text/html": new Blob([html], { type: "text/html" }),
				}),
			]);
		} catch {
			await navigator.clipboard.writeText(text);
		}
		toast.success(copied);
		return true;
	} catch {
		toast.error(COPY_FAILED);
		return false;
	}
}
