import { DownloadIcon } from "lucide-react";
import { useId, useState } from "react";

import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";

interface WorkspacePracticeFilesProps {
	files: Record<string, string>;
	pending?: boolean;
	onSave?: (filename: string, source: string) => Promise<boolean>;
	onDownload?: () => void;
}

export function WorkspacePracticeFiles({
	files,
	pending = false,
	onSave,
	onDownload,
}: WorkspacePracticeFilesProps) {
	const shown = Object.entries(files).filter(
		([filename]) => filename.endsWith(".ts") || filename === "practice.md",
	);
	if (shown.length === 0) {
		return null;
	}
	return (
		<Section
			title="Files"
			actions={
				onDownload && (
					<Button variant="outline" pending={pending} onClick={onDownload}>
						<DownloadIcon aria-hidden />
						Download files
					</Button>
				)
			}
		>
			{shown.map(([filename, source]) => (
				<Collapsible key={filename} defaultOpen={filename.endsWith("workflow.ts")}>
					<CollapsibleSummary>{filename}</CollapsibleSummary>
					<CollapsibleContent>
						<PracticeSourceFile
							filename={filename}
							source={source}
							pending={pending}
							onSave={onSave}
						/>
					</CollapsibleContent>
				</Collapsible>
			))}
		</Section>
	);
}

function PracticeSourceFile({
	filename,
	source,
	pending,
	onSave,
}: {
	filename: string;
	source: string;
	pending: boolean;
	onSave?: WorkspacePracticeFilesProps["onSave"];
}) {
	const fieldId = useId();
	const [text, setText] = useState<string>();
	if (text !== undefined && onSave) {
		return (
			<form
				className="flex flex-col gap-3"
				onSubmit={(event) => {
					event.preventDefault();
					void onSave(filename, text).then((saved) => {
						if (saved) {
							setText(undefined);
						}
					});
				}}
			>
				<Label htmlFor={fieldId}>{filename}</Label>
				<Textarea
					id={fieldId}
					value={text}
					onChange={(event) => setText(event.currentTarget.value)}
					rows={12}
					maxLength={786_432}
					spellCheck={false}
					required
				/>
				<div className="flex gap-2">
					<Button type="submit" pending={pending} disabled={text === source || text.trim() === ""}>
						Save draft
					</Button>
					<Button variant="ghost" disabled={pending} onClick={() => setText(undefined)}>
						Cancel
					</Button>
				</div>
			</form>
		);
	}
	return (
		<CodeBlock size="sm">
			<CodeBlockHeader>
				<CodeBlockTitle>{filename}</CodeBlockTitle>
				<CodeBlockActions>
					{onSave && (
						<Button variant="ghost" size="sm" onClick={() => setText(source)}>
							Edit file
						</Button>
					)}
					<CopyButton value={source} aria-label={`Copy ${filename}`} />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent className="max-h-96" wrap lineNumbers>
				{source}
			</CodeBlockContent>
		</CodeBlock>
	);
}
