// The landing page asks these before anyone uses a passkey, so they stay apart from the prompt and its schemas.

export function passkeysSupported(): boolean {
	return (
		typeof PublicKeyCredential !== "undefined" &&
		typeof PublicKeyCredential.parseCreationOptionsFromJSON === "function" &&
		typeof PublicKeyCredential.parseRequestOptionsFromJSON === "function" &&
		typeof PublicKeyCredential.prototype.toJSON === "function"
	);
}
/** The browser reports a dismissed, timed-out or refused passkey prompt as one of these. */
export function passkeyPromptCanceled(error: unknown): boolean {
	return (
		error instanceof DOMException &&
		(error.name === "NotAllowedError" || error.name === "AbortError")
	);
}
