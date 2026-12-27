import { type ComponentProps, useLayoutEffect, useRef } from "react";

import type { PracticeGuide, PracticeVisual } from "@/api/types.gen";
import { Button } from "@/components/ui/button";

import { readSvgFile } from "./practice-guidance-draft";

/** Read one practice picture into the current draft. The editor displays errors beside its action. */
export function SvgFileInput({
	disabled,
	draft,
	onRead,
	onError,
	...trigger
}: Pick<ComponentProps<typeof Button>, "children" | "aria-describedby" | "disabled"> & {
	/** A new draft supersedes a pending upload. */
	draft: PracticeGuide | PracticeVisual;
	onRead: (svg: string, name: string) => void;
	onError: (message: string | undefined) => void;
}) {
	const picker = useRef<HTMLInputElement>(null);
	const pending = useRef<ReturnType<typeof readSvgFile> | undefined>(undefined);
	const currentDraft = useRef<typeof draft | undefined>(draft);
	useLayoutEffect(() => {
		currentDraft.current = draft;
		return () => {
			currentDraft.current = undefined;
		};
	}, [draft]);

	async function read(file: File) {
		const request = readSvgFile(file);
		pending.current = request;
		const result = await request;
		if (pending.current !== request || currentDraft.current !== draft) {
			return;
		}
		pending.current = undefined;
		if ("problem" in result) {
			onError(result.problem);
			return;
		}
		onError(undefined);
		onRead(result.svg, file.name);
	}

	return (
		<>
			{/* `ui/file-input` would load its drop zone and file list with this form, which shows neither. */}
			<Button
				type="button"
				variant="outline"
				size="sm"
				disabled={disabled}
				onClick={() => picker.current?.click()}
				{...trigger}
			/>
			<input
				ref={picker}
				type="file"
				accept=".svg,image/svg+xml"
				aria-label="SVG file"
				className="hidden"
				disabled={disabled}
				onChange={(event) => {
					const file = event.target.files?.[0];
					// Cleared so choosing the same file again still reports a change.
					event.target.value = "";
					if (file) {
						void read(file);
					}
				}}
			/>
		</>
	);
}
