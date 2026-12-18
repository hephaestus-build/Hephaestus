/**
 * The client-storage key of the feedback link of one node. Node ids repeat across files, so the file is part of the
 * key. `figma.fileKey` is often undefined, for development and public plugins: without it nothing identifies the file,
 * so there is no key, and the plugin neither stores nor follows a link (a wrong link would show another work's feedback).
 */
export function feedbackLinkKey(
	origin: string,
	fileKey: string | undefined,
	nodeId: string,
): string | undefined {
	if (fileKey === undefined || fileKey === "") {
		return undefined;
	}
	return `hephaestus-feedback:${origin}:${encodeURIComponent(fileKey)}:${encodeURIComponent(nodeId)}`;
}
