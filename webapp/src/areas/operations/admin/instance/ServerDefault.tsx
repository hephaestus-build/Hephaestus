import { Button } from "@/components/ui/button";

export interface ServerDefaultProps {
	/** What the configuration of this server sets when no admin saved a choice. */
	defaultOn: boolean;
	/** No admin saved a choice, so the default applies. */
	inUse: boolean;
	pending: boolean;
	/** What the setting switches, for the name of the button. */
	subject: string;
	onUse: () => void;
}

/** Says whether a setting follows the default of the server, and removes the saved choice. */
export function ServerDefault({ defaultOn, inUse, pending, subject, onUse }: ServerDefaultProps) {
	const value = defaultOn ? "on" : "off";
	if (inUse) {
		return (
			<p className="text-sm text-muted-foreground">
				This is the default of this server. No admin chose a value.
			</p>
		);
	}
	return (
		<div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
			<p>An admin chose this value. The default of this server is {value}.</p>
			<Button
				variant="link"
				size="sm"
				className="px-0"
				disabled={pending}
				aria-label={`Use the default (${subject})`}
				data-agent-confirm={`Removes the saved choice, and applies the default of this server to ${subject}.`}
				onClick={onUse}
			>
				Use the default
			</Button>
		</div>
	);
}
