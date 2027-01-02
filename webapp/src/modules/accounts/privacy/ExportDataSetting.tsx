import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { hasText } from "@/lib/text";

import { SettingsRow } from "@/modules/platform/navigation/shared/SettingsGroup";

/** Where the reader's data export stands. `stalled`: the server still works on it after three minutes. */
export type DataExportState = "idle" | "requesting" | "preparing" | "ready" | "stalled" | "failed";

export interface ExportDataSettingProps {
	state: DataExportState;
	downloading: boolean;
	onRequest: () => void;
	onDownload: () => void;
}

const STATUS_TEXT = {
	idle: undefined,
	requesting: "Requesting export…",
	preparing: "Preparing your export… This can take a moment.",
	ready: "Your export is ready to download.",
	stalled: "This is taking longer than expected. Try again.",
	failed: "We could not prepare your export. Try again.",
} satisfies Record<DataExportState, string | undefined>;

const REQUEST_LABEL = {
	idle: "Export",
	requesting: "Requesting…",
	preparing: "Preparing…",
	stalled: "Export again",
	failed: "Export again",
} satisfies Record<Exclude<DataExportState, "ready">, string>;

/** The data export (GDPR Art. 15 and 20): request it, follow its preparation, then download it. */
export function ExportDataSetting({
	state,
	downloading,
	onRequest,
	onDownload,
}: ExportDataSettingProps) {
	const statusText = STATUS_TEXT[state];
	return (
		<SettingsRow
			id="export"
			label={SETTINGS.export.label}
			description={
				<>
					<p>
						One file with everything that Hephaestus stores about you. What other people wrote is
						left out.
					</p>
					{/* In the page before the request, so a screen reader announces each step of the export. */}
					<AlertRegion>{hasText(statusText) && <p>{statusText}</p>}</AlertRegion>
				</>
			}
		>
			{state === "ready" ? (
				<Button pending={downloading} variant="outline" size="sm" onClick={onDownload}>
					{downloading ? "Downloading…" : "Download"}
				</Button>
			) : (
				<Button
					pending={state === "requesting" || state === "preparing"}
					variant="outline"
					size="sm"
					aria-label={state === "idle" ? "Export data" : undefined}
					data-agent-confirm="Starts an export of your personal data, which you can then download."
					onClick={onRequest}
				>
					{REQUEST_LABEL[state]}
				</Button>
			)}
		</SettingsRow>
	);
}
