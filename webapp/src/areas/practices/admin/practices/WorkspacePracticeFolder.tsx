import { useId, useRef, useState } from "react";
import { CreatePracticeRequestSchema } from "@/api/schemas.gen";
import type { PracticeFileCheckRequest } from "@/api/types.gen";
import { Alert, AlertDescription, AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { readPracticeFolder } from "./practice-folder";

const identifier = CreatePracticeRequestSchema.properties.slug;
const validName = new RegExp(identifier.pattern, "u");

export function WorkspacePracticeFolder({
	create,
	onImport,
	disabled = false,
}: {
	onImport: (folder: PracticeFileCheckRequest, practiceSlug: string) => void;
	create?: { onReset: () => void; refusal?: string };
	disabled?: boolean;
}) {
	const triggerLabel = create ? "Choose folder" : "Import practice folder";
	const trigger = useId();
	const returnFocus = useFocusOnLeave(trigger);
	const picker = useRef<HTMLInputElement>(null);
	const [name, setName] = useState("");
	const [reading, setReading] = useState(false);
	const [folder, setFolder] = useState<Awaited<ReturnType<typeof readPracticeFolder>>>();
	return (
		<div className="space-y-2">
			<p className="text-sm text-muted-foreground">
				Choose a folder containing practice.md and its files (768 KiB total maximum). Hephaestus
				skips .DS_Store, Thumbs.db and desktop.ini.
			</p>
			<Button
				type="button"
				size="sm"
				variant="outline"
				pending={reading}
				id={trigger}
				disabled={disabled}
				onClick={() => picker.current?.click()}
			>
				{reading ? "Reading…" : triggerLabel}
			</Button>
			<input
				className="hidden"
				type="file"
				aria-label="Practice folder"
				multiple
				{...{ webkitdirectory: "" }}
				ref={picker}
				disabled={disabled || reading}
				onChange={(event) => {
					const files = [...(event.currentTarget.files ?? [])];
					event.currentTarget.value = "";
					if (files.length === 0) {
						return;
					}
					create?.onReset();
					const root = files[0]?.webkitRelativePath.split("/")[0] ?? "";
					if (create && (!validName.test(root) || root.length > identifier.maxLength)) {
						setFolder({
							problem:
								"Choose a folder with an available identifier of 1–64 lowercase letters, numbers and single hyphens.",
						});
						return;
					}
					setName(root);
					setFolder(undefined);
					setReading(true);
					void readPracticeFolder(files).then((result) => {
						setFolder(result);
						setReading(false);
					});
				}}
			/>
			<AlertRegion>
				{reading && "Reading files…"}
				{folder &&
					("problem" in folder ? (
						<Alert variant="destructive">
							<AlertDescription>{folder.problem}</AlertDescription>
						</Alert>
					) : (
						<>
							{create && <p className="text-sm wrap-anywhere">New draft: {name}</p>}
							<ul className="text-sm wrap-anywhere">
								{Object.keys(folder.files).map((path) => (
									<li key={path}>{path}</li>
								))}
							</ul>
						</>
					))}
				{create?.refusal !== undefined && (
					<Alert variant="destructive">
						<AlertDescription className="wrap-anywhere whitespace-pre-wrap">
							{create.refusal}
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{folder && "files" in folder && (
				<div className="flex flex-wrap gap-2">
					<Button
						type="button"
						disabled={disabled}
						pending={create !== undefined && disabled}
						onClick={() => onImport(folder, name)}
					>
						Save draft from files
					</Button>
					<Button
						type="button"
						disabled={disabled}
						variant="outline"
						ref={returnFocus}
						onClick={() => {
							create?.onReset();
							setFolder(undefined);
						}}
					>
						Cancel
					</Button>
				</div>
			)}
		</div>
	);
}
