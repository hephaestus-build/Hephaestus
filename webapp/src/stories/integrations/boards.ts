import { useEffect, useState } from "react";
import type { Board, Prefix } from "@/domain/integrations/contract/define-integration";

interface Collection {
	prefix: Prefix;
	name: string;
	load: () => Promise<{ board: Board }>;
}

export const tools: readonly Collection[] = [
	{
		prefix: "GH",
		name: "GitHub",
		load: async () => import("@/integrations/github/foundations/board"),
	},
	{
		prefix: "GL",
		name: "GitLab",
		load: async () => import("@/integrations/gitlab/foundations/Lifecycle/board"),
	},
	{
		prefix: "SL",
		name: "Slack",
		load: async () => import("@/integrations/slack/foundations/Lifecycle/board"),
	},
	{
		prefix: "OL",
		name: "Outline",
		load: async () => import("@/integrations/outline/foundations/board"),
	},
	{
		prefix: "FG",
		name: "Figma",
		load: async () => import("@/integrations/figma/foundations/board"),
	},
];

/** Keep the index and navigation available while the five independent galleries load. */
export function useBoards() {
	const [loaded, setLoaded] = useState<Partial<Record<Prefix, Board | null>>>({});
	useEffect(() => {
		let active = true;
		async function loadBoard(tool: Collection) {
			let value: Board | null;
			try {
				const { board } = await tool.load();
				value = board;
			} catch {
				value = null;
			}
			if (active) {
				setLoaded((previous) => ({ ...previous, [tool.prefix]: value }));
			}
		}
		for (const tool of tools) {
			void loadBoard(tool);
		}
		return () => {
			active = false;
		};
	}, []);
	return tools.map((tool) => ({ ...tool, board: loaded[tool.prefix] }));
}

export function boardUrl(tool: string) {
	const name = tool.toLowerCase();
	const page = name === "gitlab" || name === "slack" ? "lifecycleguide" : "lifecycle";
	return `./?path=/story/integrations-${name}-foundations-${page}--board`;
}
