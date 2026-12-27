/** The SDK hides the native input from the accessibility tree. Only the trigger has a name. */
export function filePicker(canvas: HTMLElement) {
	const input = canvas.querySelector('input[type="file"]');
	if (!(input instanceof HTMLInputElement)) {
		throw new Error("The file picker has no native input");
	}
	return input;
}

/** Simulate the OS returning a file. The native input does not receive pointer events. */
export function chooseFile(canvas: HTMLElement, file: File) {
	const input = filePicker(canvas);
	const selection = new DataTransfer();
	selection.items.add(file);
	input.files = selection.files;
	input.dispatchEvent(new Event("change", { bubbles: true }));
}
