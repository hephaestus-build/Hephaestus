import { type ComponentProps, useLayoutEffect, useRef } from "react";

import type { PracticeGuide, PracticeVisual } from "@/api/types.gen";
import { FileInput, FileInputTrigger } from "@/components/ui/file-input";

import { readSvgFile, wrongSvgType } from "./practice-guidance-draft";

/** Read one practice picture into the current draft. The editor displays errors beside its action. */
export function SvgFileInput({
	disabled,
	draft,
	onRead,
	onError,
	...trigger
}: Pick<ComponentProps<typeof FileInputTrigger>, "children" | "aria-describedby" | "disabled"> & {
	/** A new draft supersedes a pending upload. */
	draft: PracticeGuide | PracticeVisual;
	onRead: (svg: string, name: string) => void;
	onError: (message: string | undefined) => void;
}) {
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
		<FileInput
			accept={[".svg", "image/svg+xml"]}
			value={[]}
			disabled={disabled}
			onReject={([rejection]) => {
				if (rejection) {
					pending.current = undefined;
					onError(wrongSvgType(rejection.file));
				}
			}}
			onValueChange={([file]) => {
				if (file) {
					void read(file);
				}
			}}
		>
			<FileInputTrigger {...trigger} />
		</FileInput>
	);
}
