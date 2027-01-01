/** Keep the file key. A frame or version in a pasted link never limits what the connection reads. */
export function fileKey(link: string) {
	const url = URL.parse(link.trim());
	if (!url || url.origin !== "https://www.figma.com" || url.username || url.password) {
		return;
	}
	return /^\/(?:file|design|board)\/(?<key>[A-Za-z0-9_-]{1,128})(?:\/[^/]*)?\/?$/u.exec(
		url.pathname,
	)?.groups?.key;
}

export function selectionScope(value: string) {
	const id = value.trim();
	if (/^\d{1,30}$/u.test(id)) {
		return `folder:${id}`;
	}
	const key = fileKey(id);
	return key === undefined ? undefined : `file:${key}`;
}

/** The text that `selectionScope` reads as this scope. */
export function scopeText(scope: string) {
	return scope.startsWith("file:")
		? `https://www.figma.com/file/${scope.slice("file:".length)}`
		: scope.slice("folder:".length);
}

/** Send only the file, frame and optional version. A share link can carry private extra parameters. */
export function designAddress(href: string) {
	const key = fileKey(href);
	if (key === undefined) {
		return;
	}
	const url = new URL(href);
	const [node, duplicate] = url.searchParams.getAll("node-id");
	const versions = url.searchParams.getAll("version-id");
	if (node === undefined || duplicate !== undefined || !/^\d{1,20}[-:]\d{1,20}$/u.test(node)) {
		return;
	}
	if (
		versions.length > 1 ||
		(versions[0] !== undefined && !/^[a-zA-Z0-9_-]{1,128}$/u.test(versions[0]))
	) {
		return;
	}
	url.pathname = `/${url.pathname.split("/")[1] ?? "design"}/${key}`;
	url.search = "";
	url.hash = "";
	url.searchParams.set("node-id", node);
	if (versions[0] !== undefined) {
		url.searchParams.set("version-id", versions[0]);
	}
	return url.href;
}

export function linkedFrame(anchor: string) {
	const parsed = /^frame:(?<node>\d{1,20}:\d{1,20})(?:@(?<version>[A-Za-z0-9_-]{1,128}))?$/u.exec(
		anchor,
	);
	const node = parsed?.groups?.node;
	return node === undefined ? undefined : { node, version: parsed?.groups?.version };
}
