import { TriangleAlertIcon } from "lucide-react";

import { Notice } from "~/components/common/Notice";
import {
	EXTENSION_TOO_OLD,
	type ExtensionTooOld,
	extensionTooOldText,
} from "~/shared/server-version";

export function ExtensionTooOldNotice(facts: ExtensionTooOld & { instanceHost: string }) {
	return (
		<Notice icon={TriangleAlertIcon} tone="warning" title={EXTENSION_TOO_OLD}>
			{extensionTooOldText(facts)}
		</Notice>
	);
}
