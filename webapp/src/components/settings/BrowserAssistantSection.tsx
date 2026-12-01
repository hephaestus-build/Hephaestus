import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";

export interface BrowserAssistantSectionProps {
	/** Whether the assistant built into this browser may use the page tools for this account. */
	granted: boolean;
	onGrantedChange: (granted: boolean) => void;
}

/**
 * The person's grant for the assistant built into this browser (ADR 0170 decision 7). The grant is
 * kept in this browser, so the section has no loading or error state. The route leaves the section
 * out under No AI, while the feature is off, and in a browser without an assistant that can use it.
 */
export function BrowserAssistantSection({
	granted,
	onGrantedChange,
}: BrowserAssistantSectionProps) {
	return (
		<section
			id="browser-assistant"
			className="scroll-mt-20 space-y-4"
			aria-labelledby="browser-assistant-heading"
		>
			<h2 id="browser-assistant-heading" className="text-xl font-semibold">
				Browser assistant
			</h2>
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel htmlFor="browser-assistant-granted">
						Let this browser’s assistant use Hephaestus pages
					</FieldLabel>
					<FieldDescription>
						When you ask, the assistant built into this browser can read the page you are on, fill
						in fields and open pages. You press every button that saves. It sees what the page shows
						you. Off until you turn it on, and only in this browser.
					</FieldDescription>
				</FieldContent>
				{/* A grant that an assistant changed for itself would be a bad record (ADR 0170 decision 4). */}
				<Switch
					id="browser-assistant-granted"
					data-agent-hidden
					checked={granted}
					// The switch shows the saved value, so it refuses the change and asks for it instead.
					onCheckedChange={(next, details) => {
						details.cancel();
						onGrantedChange(next);
					}}
				/>
			</Field>
		</section>
	);
}
