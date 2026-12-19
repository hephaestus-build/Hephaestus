/**
 * The client-storage key of the feedback link of one node. Node IDs repeat across files, so the file is part of the
 * key. Without a file ID nothing identifies the file, so there is no key, and the plugin neither stores nor follows a
 * link: a wrong link would show another work's feedback.
 */
export function feedbackLinkKey(
	origin: string,
	fileId: string | undefined,
	nodeId: string,
): string | undefined {
	if (fileId === undefined || fileId === "") {
		return undefined;
	}
	return `hephaestus-feedback:${origin}:${encodeURIComponent(fileId)}:${encodeURIComponent(nodeId)}`;
}

/** The plugin-data key under which the document keeps the file ID of the feedback links. */
export const FILE_ID_KEY = "feedback-file-id";

/** The part of Figma's document node that keeps the file ID: the plugin's own plugin data. */
export interface FileIdStore {
	readonly getPluginData: (this: FileIdStore, key: string) => string;
	readonly setPluginData: (this: FileIdStore, key: string, value: string) => void;
}

/**
 * The ID that tells this file apart in the feedback links of this device. Figma gives `figma.fileKey` only to private
 * plugins, so the plugin keeps a random ID in the document's plugin data, which only this plugin reads. With `create`,
 * a file without one gets one. Figma's docs do not say whether a copy of a file keeps plugin data. If a copy keeps the
 * ID, its links open the same feedback on this device. A file that refuses the read or the write has none.
 */
export function feedbackFileId(store: FileIdStore, create?: () => string): string | undefined {
	try {
		const known = store.getPluginData(FILE_ID_KEY);
		if (known !== "" || create === undefined) {
			return known === "" ? undefined : known;
		}
		const created = create();
		store.setPluginData(FILE_ID_KEY, created);
		return created;
	} catch {
		return undefined;
	}
}

/** A random ID of 128 bits. Figma's main thread has no Web Crypto, and the ID only tells files apart: it is no secret. */
export function randomFileId(random: () => number = Math.random): string {
	let id = "";
	for (let index = 0; index < 8; index += 1) {
		id += Math.floor(random() * 0x1_00_00)
			.toString(16)
			.padStart(4, "0");
	}
	return id;
}
