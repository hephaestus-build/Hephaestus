import { type ComponentProps, useLayoutEffect, useRef } from "react";

import { Button } from "@/components/ui/button";

import { readSvgFile } from "./practice-guidance-draft";

/**
 * Read one practice picture into the current draft. The editor displays errors beside its action.
 * An edit made during the read stays: the picture goes to the `onRead` of the latest render. A new
 * `key` drops a file that is still being read.
 */
export function SvgFileInput({
	disabled,
	onRead,
	onError,
	...trigger
}: Pick<ComponentProps<typeof Button>, "children" | "aria-describedby" | "disabled"> & {
	onRead: (svg: string, name: string) => void;
	onError: (message: string | undefined) => void;
}) {
	const picker = useRef<HTMLInputElement>(null);
	const pending = useRef<ReturnType<typeof readSvgFile> | undefined>(undefined);
	const latestOnRead = useRef(onRead);
	useLayoutEffect(() => {
		latestOnRead.current = onRead;
	}, [onRead]);
	useLayoutEffect(
		() => () => {
			pending.current = undefined;
		},
		[],
	);

	async function read(file: File) {
		const request = readSvgFile(file);
		pending.current = request;
		const result = await request;
		if (pending.current !== request) {
			return;
		}
		pending.current = undefined;
		if ("problem" in result) {
			onError(result.problem);
			return;
		}
		onError(undefined);
		latestOnRead.current(result.svg, file.name);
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
