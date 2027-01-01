import { createElement, lazy } from "react";
import { getFigmaFile } from "@/api/sdk.gen";
import type { OwnItemRead } from "@/integrations/define-integration";

const FilePage = lazy(async () => ({ default: (await import("./FilePage")).FilePage }));
const frame = /^[0-9]{1,20}:[0-9]{1,20}$/;
export const readFile: OwnItemRead = async (path, signal) => {
	const { data } = await getFigmaFile({ path, signal, throwOnError: true });
	return {
		...data.work,
		history: [],
		partLabel: (anchor) =>
			data.parts.find((part) => part.place === anchor)?.content.trim() ??
			(frame.test(anchor) ? `Frame ${anchor}` : null),
		detail: () => ({
			renderItem: (parts) => createElement(FilePage, { ...parts, path, file: data }),
			renderPart: (anchor, parts) =>
				frame.test(anchor)
					? createElement(FilePage, { ...parts, path, file: data, node: anchor })
					: undefined,
		}),
	};
};
