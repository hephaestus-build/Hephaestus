import { type ComponentType, type ReactNode, useState } from "react";
import { Button } from "@/components/ui/button";

interface ExampleState {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	onClose: () => void;
}

/** Give standalone dialogs a caller. A spy alone leaves the dialog open when Escape requests dismissal. */
export function DialogExample({
	initialOpen = true,
	onOpenChange,
	onClose,
	children,
}: {
	initialOpen?: boolean;
	onOpenChange?: (open: boolean, ...details: unknown[]) => void;
	onClose?: () => void;
	children: (state: ExampleState) => ReactNode;
}) {
	const [open, setOpen] = useState(initialOpen);
	return (
		<>
			<Button variant="outline" onClick={() => setOpen(true)}>
				Open dialog
			</Button>
			{children({
				open,
				onOpenChange(next, ...details: unknown[]) {
					setOpen(next);
					onOpenChange?.(next, ...details);
				},
				onClose() {
					setOpen(false);
					onClose?.();
				},
			})}
		</>
	);
}

/** Dialogs with an open prop can share the entire story renderer. */
export function renderDialog<
	Props extends { open: boolean; onOpenChange: (open: boolean) => void },
>(Dialog: ComponentType<Props>) {
	return function Example(args: Props) {
		return (
			<DialogExample initialOpen={args.open} onOpenChange={args.onOpenChange}>
				{({ open, onOpenChange }) => <Dialog {...args} open={open} onOpenChange={onOpenChange} />}
			</DialogExample>
		);
	};
}
