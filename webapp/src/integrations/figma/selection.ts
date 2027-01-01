/** Keep the file key. A frame or version in a pasted link never limits what the connection reads. */
export function fileKey(link: string) {
	const url = URL.parse(link.trim());
	if (!url || url.origin !== "https://www.figma.com" || url.username || url.password) {
		return undefined;
	}
	return /^\/(?:file|design|board)\/([A-Za-z0-9_-]{1,128})(?:\/[^/]*)?\/?$/.exec(url.pathname)?.[1];
}

export function selectionScope(value: string) {
	const id = value.trim();
	if (/^\d{1,30}$/.test(id)) {
		return `folder:${id}`;
	}
	const key = fileKey(id);
	return key ? `file:${key}` : undefined;
}

/** Send only the file, frame and optional version. A share link can carry private extra parameters. */
export function designAddress(href: string) {
	const key = fileKey(href);
	if (!key) {
		return undefined;
	}
	const url = new URL(href);
	const [node, duplicate] = url.searchParams.getAll("node-id");
	const versions = url.searchParams.getAll("version-id");
	if (!node || duplicate !== undefined || !/^\d{1,20}[-:]\d{1,20}$/.test(node)) {
		return undefined;
	}
	if (
		versions.length > 1 ||
		(versions[0] !== undefined && !/^[a-zA-Z0-9_-]{1,128}$/.test(versions[0]))
	) {
		return undefined;
	}
	url.pathname = `/${url.pathname.split("/")[1]}/${key}`;
	url.search = "";
	url.hash = "";
	url.searchParams.set("node-id", node);
	if (versions[0]) {
		url.searchParams.set("version-id", versions[0]);
	}
	return url.href;
}

export function linkedFrame(anchor: string) {
	const parsed = /^frame:(\d{1,20}:\d{1,20})(?:@([A-Za-z0-9_-]{1,128}))?$/.exec(anchor);
	return parsed?.[1] ? { node: parsed[1], version: parsed[2] } : undefined;
}
