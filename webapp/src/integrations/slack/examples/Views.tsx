import { cn } from "cn";
import { XIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Button } from "@/integrations/slack/components/Button";
import { InputBlock } from "@/integrations/slack/components/InputBlock";
import { Option } from "@/integrations/slack/components/Option";
import { icon } from "@/integrations/slack/foundations/metrics";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

const notifications = [
	"Mentions",
	"Channels set to “all new posts”",
	"Direct messages",
	"Threads",
	"Reactions",
	"Invitations",
	"Apps",
	"Reminders",
] as const;
export function Views({
	register = "native",
	name,
	filters,
	dense = false,
	unread = false,
}: {
	name?: string;
	register?: Register;
	filters?: readonly (typeof notifications)[number][];
	dense?: boolean;
	unread?: boolean;
}) {
	const canSave = Boolean(name?.trim()) && (filters?.length ?? 0) > 0;
	return (
		<div className={cn(s.root, s.surface, s.floating, v.modal)} data-register={register}>
			<div className={s.row}>
				<strong className={cn(s.heading, s.grow)}>Create a new view</strong>
				<XIcon aria-hidden size={icon.heading} />
			</div>
			<InputBlock label="View name" value={name} />
			<div className={v.line} />
			<b>Layout</b>
			<div className={s.row}>
				<Option label="Detailed" kind="radio" checked={!dense} />
				<Option label="Dense" kind="radio" checked={dense} />
			</div>
			<div className={v.line} />
			<div className={s.row}>
				<b className={s.grow}>Only show unreads</b>
				<span className={v.toggle} data-on={unread}>
					<span className="sr-only">{unread ? "On" : "Off"}</span>
				</span>
			</div>
			<b>Filter by</b>
			{notifications.map((label) => (
				<Option key={label} label={label} checked={filters?.includes(label)} />
			))}
			<div className={v.end}>
				<Button label="Cancel" />
				<Button label="Save" variant="primary" state={canSave ? "rest" : "disabled"} />
			</div>
		</div>
	);
}
