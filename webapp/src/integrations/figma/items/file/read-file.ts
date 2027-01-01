import { createElement, lazy } from "react";
import { getFigmaFile } from "@/api/sdk.gen";
import type { OwnItemRead } from "@/domain/integrations/contract/define-integration";
import { linkedFrame } from "@/integrations/figma/selection";

const FilePage = lazy(async () => {
	const module = await import("./FilePage");
	return { default: module.FilePage };
});
export const readFile: OwnItemRead = async (path, signal) => {
	const { data } = await getFigmaFile({ path, signal, throwOnError: true });
	return {
		...data.work,
		history: [],
		partLabel: (anchor) => {
			const frame = linkedFrame(anchor);
			if (!frame) {
				return null;
			}
			return (
				data.parts.find((part) => part.place === frame.node)?.content.trim() ??
				`Frame ${frame.node}`
			);
		},
		detail: () => ({
			renderItem: (parts) => createElement(FilePage, { ...parts, path, file: data }),
			renderPart: (anchor, parts) => {
				const frame = linkedFrame(anchor);
				return frame
					? createElement(FilePage, { ...parts, path, file: data, ...frame, key: anchor })
					: undefined;
			},
		}),
	};
};
