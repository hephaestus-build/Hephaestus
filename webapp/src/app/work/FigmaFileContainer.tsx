import { useState } from "react";

import type { FigmaFilePage } from "@/api/types.gen";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { FilePage, type FileTab } from "@/integrations/figma/items/file/FilePage";
import { useFilePart } from "@/modules/context/integrations/figma/work/use-file-part";

interface FigmaFileContainerProps {
	path: { workspaceSlug: string; itemId: string };
	file: FigmaFilePage;
	node?: string;
	version?: string;
	parts: ItemParts;
}

/** The page of a file, or of one frame of it, which reads each tab as the reader opens it. */
export function FigmaFileContainer({ path, file, node, version, parts }: FigmaFileContainerProps) {
	const [tab, setTab] = useState<FileTab>("design");
	const { nodes, state } = useFilePart({ path, file, tab, node, version });
	return (
		<FilePage
			{...parts}
			node={node}
			version={version}
			nodes={nodes}
			tab={tab}
			onTabChange={setTab}
			state={state}
		/>
	);
}
