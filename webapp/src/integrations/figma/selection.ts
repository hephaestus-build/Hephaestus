/** Keep the file key. A frame or version in a pasted link never limits what the connection reads. */
export function fileKey(link: string) {
	const url = URL.parse(link.trim());
	if (!url || url.origin !== "https://www.figma.com" || url.username || url.password)
		return undefined;
	return /^\/(?:file|design|board)\/([A-Za-z0-9_-]{1,128})(?:\/[^/]*)?\/?$/.exec(url.pathname)?.[1];
}

export function selectionScope(value: string) {
	const id = value.trim();
	if (/^\d{1,30}$/.test(id)) return `folder:${id}`;
	const key = fileKey(id);
	return key ? `file:${key}` : undefined;
}
