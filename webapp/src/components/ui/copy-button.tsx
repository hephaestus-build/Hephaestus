import { cn } from "cn";
import { CheckIcon, CircleAlertIcon, CopyIcon } from "lucide-react";
import { useEffect, useState, type ComponentProps } from "react";
import { flushSync } from "react-dom";

import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

const feedback = {
	ready: { Icon: CopyIcon, message: "", tone: undefined, duration: undefined },
	pending: { Icon: CopyIcon, message: "", tone: undefined, duration: undefined },
	copied: { Icon: CheckIcon, message: "Copied", tone: "text-success", duration: 2000 },
	failed: {
		Icon: CircleAlertIcon,
		message: "Could not copy. Try again.",
		tone: "text-destructive",
		duration: 4000,
	},
};

/**
 * **Use it** beside a reference, link or code block to copy plain text.
 * **Not for** exporting formatted text. Use Button with a rich clipboard action.
 *
 * Name the subject with `aria-label` when several values can be copied. The hint shows that name.
 * After a press, the hint says whether the copy worked, also on a touch screen.
 * The button keeps its name and focus while it announces the outcome.
 *
 * [UI SDK Button](https://ui-sdk.dev/docs/react/components/button) · [UI SDK Tooltip](https://ui-sdk.dev/docs/react/components/tooltip)
 */
function CopyButton({
	value,
	"aria-label": label = "Copy",
	className,
	...props
}: Pick<ComponentProps<typeof Button>, "aria-label" | "ref" | "disabled" | "className"> & {
	/** The full text, even when the displayed value is shortened. */
	value: string;
}) {
	const [result, setResult] = useState<keyof typeof feedback>("ready");
	const [hinted, setHinted] = useState(false);
	const { Icon, message, tone, duration } = feedback[result];
	const open = hinted || message !== "";

	useEffect(() => {
		if (duration === undefined) {
			return;
		}
		const timeout = setTimeout(() => setResult("ready"), duration);
		return () => clearTimeout(timeout);
	}, [duration]);

	async function copy() {
		setResult("pending");
		try {
			await navigator.clipboard.writeText(value);
			setResult("copied");
		} catch {
			setResult("failed");
		}
	}

	return (
		<>
			<Tooltip
				type="label"
				open={open}
				onOpenChange={(next, details) => {
					const change = () => {
						setHinted(next);
						if (!next) {
							setResult((current) => (current === "pending" ? current : "ready"));
						}
					};
					if (details.reason !== "escape-key") {
						change();
						return;
					}
					flushSync(change);
					// UI SDK gives a press of Escape to the topmost popup only. With the hint closed, the same
					// press goes on to the sheet or dialog around the button.
					details.event?.target?.dispatchEvent(
						new KeyboardEvent("keydown", { key: "Escape", bubbles: true, cancelable: true }),
					);
				}}
				closeOnPress={false}
			>
				<TooltipTrigger
					render={
						<Button
							variant="quiet"
							size="icon-xs"
							{...props}
							className={cn(
								"relative pointer-coarse:before:absolute pointer-coarse:before:-inset-2.5",
								className,
							)}
							data-copied={result === "copied" || undefined}
							pending={result === "pending"}
							pendingAnnouncement="Copying"
							focusableWhenDisabled
							aria-label={label}
							onClick={() => {
								void copy();
							}}
						/>
					}
				>
					<Icon
						key={message}
						aria-hidden
						className={cn(
							"size-3.5",
							message !== "" &&
								"transition-[opacity,scale] duration-150 ease-enter starting:opacity-0 motion-safe:starting:scale-75",
							tone,
						)}
					/>
				</TooltipTrigger>
				{/* `aria-label` keeps the button's name while the visible words change. The words are absent
				    while closed, so the text of a surrounding passage stays its own, and nothing is left to fade. */}
				<TooltipContent aria-label={label} className={cn(!open && "transition-none")}>
					{open && (message || label)}
				</TooltipContent>
			</Tooltip>
			<span aria-live="polite" className="sr-only">
				{message}
			</span>
		</>
	);
}

export { CopyButton };
