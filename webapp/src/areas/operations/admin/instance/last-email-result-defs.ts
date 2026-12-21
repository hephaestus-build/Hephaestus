import { CircleCheckIcon, MailQuestionIcon, MailXIcon } from "lucide-react";

import type { LastEmail } from "@/api/types.gen";
import type { StatusDefs } from "@/components/common/status-def";

export const LAST_EMAIL_RESULT_DEFS: StatusDefs<LastEmail["result"]> = {
	SENT: {
		label: "Sent",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The mail server accepted the email.",
	},
	UNCONFIRMED: {
		label: "Not confirmed",
		icon: MailQuestionIcon,
		badgeVariant: "warning",
		description:
			"The mail server may have accepted the email but did not confirm it. Hephaestus does not send it again.",
	},
	NOT_SENT: {
		label: "Not sent",
		icon: MailXIcon,
		badgeVariant: "destructive",
		description: "The email did not leave this instance. Send a test email to see the cause.",
	},
};
