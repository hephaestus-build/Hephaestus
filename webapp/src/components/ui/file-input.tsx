import {
	FileInput as FileInputPrimitive,
	FileInputDropzone as Dropzone,
	FileInputTrigger as Trigger,
} from "@ui-sdk/react/file-input";
import type { ComponentProps } from "react";

import { buttonVariants } from "@/components/ui/button";
import { partClass } from "@/components/ui/part-class";

/**
 * **Use it** to choose files from the device. Add a drop zone for drag and paste.
 * **Not for** editing the contents of a text file. Use Textarea for that.
 *
 * Give the trigger a visible name. Keep it available in a drop zone for keyboard users.
 * Set `name` for form submission. Omit it to process a choice immediately and allow a retry.
 * Use `onReject` to explain a failed check. The application reads and uploads accepted files.
 *
 * [APG button](https://www.w3.org/WAI/ARIA/apg/patterns/button/) · [UI SDK](https://ui-sdk.dev/docs/react/components/file-input)
 */
function FileInput(props: ComponentProps<typeof FileInputPrimitive>) {
	return <FileInputPrimitive {...props} />;
}

/** Opens the device picker. */
function FileInputTrigger({ className, tabIndex = 0, ...props }: ComponentProps<typeof Trigger>) {
	return (
		<Trigger
			tabIndex={tabIndex}
			className={partClass(buttonVariants({ variant: "outline", size: "sm" }), className)}
			{...props}
		/>
	);
}

/** Accepts a drop or a paste while focus is inside the zone. */
function FileInputDropzone({ className, ...props }: ComponentProps<typeof Dropzone>) {
	return (
		<Dropzone
			className={partClass(
				"flex min-w-0 flex-wrap items-center justify-center gap-3 rounded-lg border border-dashed border-control-edge p-4 text-sm data-[drag-accept]:border-primary data-[drag-accept]:bg-muted data-[drag-reject]:border-destructive data-disabled:bg-muted",
				className,
			)}
			{...props}
		/>
	);
}

export { FileInput, FileInputTrigger, FileInputDropzone };
