import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertAction, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { hasText } from "@/lib/text";

import { SettingsRow } from "@/modules/platform/navigation/shared/SettingsGroup";

/** Where the reader's data export stands. `stalled`: the server still works on it after three minutes. */
export type DataExportState = "idle" | "requesting" | "preparing" | "ready" | "stalled" | "failed";

/** Records that an instance admin delivered for the reader's access request. Only the reader downloads them. */
export interface DeliveredRecords {
	id: string;
	/** After this time the records can no longer be downloaded. */
	expiresAt: Date;
}

/** The reader's delivered records: none is the usual case, so loading shows nothing. */
export type DeliveredRecordsState =
	| { status: "loading" }
	| { status: "error"; onRetry: () => void }
	| { status: "ready"; items: DeliveredRecords[] };

export interface ExportDataSettingProps {
	state: DataExportState;
	downloading: boolean;
	onRequest: () => void;
	onDownload: () => void;
	delivered: DeliveredRecordsState;
	/** The delivered records being downloaded now, if any. */
	downloadingDelivered?: string;
	onDownloadDelivered: (id: string) => void;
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

/** GDPR Art. 20 data export: request it, follow its preparation, then download it. */
export function ExportDataSetting({
	state,
	downloading,
	onRequest,
	onDownload,
	...delivery
}: ExportDataSettingProps) {
	const statusText = STATUS_TEXT[state];
	return (
		<>
			<SettingsRow
				id="export"
				label={SETTINGS.export.label}
				description={
					<>
						<p>A copy of your personal data in one file.</p>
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
			<DeliveredRecordsRows {...delivery} />
		</>
	);
}

/**
 * Records that an instance admin prepared for the reader's access request (GDPR Art. 15). Hephaestus reads them at the
 * download, so a record deleted since then is not in the file.
 */
function DeliveredRecordsRows({
	delivered,
	downloadingDelivered,
	onDownloadDelivered,
}: Pick<ExportDataSettingProps, "delivered" | "downloadingDelivered" | "onDownloadDelivered">) {
	if (delivered.status === "loading") {
		return null;
	}
	if (delivered.status === "error") {
		return (
			<Alert variant="destructive">
				<AlertTitle>We could not check for records from your access request.</AlertTitle>
				<AlertAction>
					<Button variant="outline" size="sm" onClick={delivered.onRetry}>
						Try again
					</Button>
				</AlertAction>
			</Alert>
		);
	}
	return delivered.items.map((records) => (
		<SettingsRow
			key={records.id}
			label="Records for your access request"
			description={
				<>
					Your instance admin prepared these records for your request. They expire{" "}
					<RelativeTime value={records.expiresAt} upcoming />.
				</>
			}
		>
			<Button
				pending={downloadingDelivered === records.id}
				variant="outline"
				size="sm"
				onClick={() => onDownloadDelivered(records.id)}
			>
				Download records
			</Button>
		</SettingsRow>
	));
}
