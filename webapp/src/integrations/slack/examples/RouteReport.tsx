import type { Register } from "@/domain/integrations/contract/define-integration";
import { Button } from "@/integrations/slack/components/Button";
import { Context } from "@/integrations/slack/items/thread/Context";
import { SlackMessage, type PostedMessage } from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { RichList } from "@/integrations/slack/items/thread/RichList";
import { Section, type FieldValue } from "@/integrations/slack/items/thread/Section";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface Report {
	message: PostedMessage;
	summary: string;
	fields: readonly FieldValue[];
	steps: readonly string[];
	from: Person;
	picture: { src: string; alt: string };
}
export function RouteReport({
	report,
	register = "native",
}: {
	report: Report;
	register?: Register;
}) {
	return (
		<SlackMessage register={register} message={report.message}>
			<div className={v.report}>
				<Section text={report.summary} fields={report.fields} accessory={report.picture} />
				<div className={v.line} />
				<b>Steps to reproduce</b>
				<RichList variant="ordered" items={report.steps.map((text) => ({ text }))} />
				<div className={s.row}>
					<Button label="Open report" variant="primary" />
					<Button label="Assign to me" />
				</div>
				<Context person={report.from} text="sent this report through the route form" />
			</div>
		</SlackMessage>
	);
}
