import { cn } from "cn";
import type { Piece } from "@/domain/integrations/contract/define-integration";
import { ItemReference } from "@/domain/items/ItemReference";
import { Avatar } from "@/integrations/slack/components/Avatar";
import { AvatarStack } from "@/integrations/slack/components/AvatarStack";
import { Badge } from "@/integrations/slack/components/Badge";
import { Button } from "@/integrations/slack/components/Button";
import { Counter } from "@/integrations/slack/components/Counter";
import { Emoji } from "@/integrations/slack/components/Emoji";
import { External } from "@/integrations/slack/components/External";
import { InputBlock } from "@/integrations/slack/components/InputBlock";
import { Link } from "@/integrations/slack/components/Link";
import { Modifier } from "@/integrations/slack/components/Modifier";
import { Option } from "@/integrations/slack/components/Option";
import { Presence } from "@/integrations/slack/components/Presence";
import { Progress } from "@/integrations/slack/components/Progress";
import { State } from "@/integrations/slack/components/State";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { ActivityFeed } from "@/integrations/slack/examples/Activity";
import { ActivityViews } from "@/integrations/slack/examples/ActivityViews";
import { Alert } from "@/integrations/slack/examples/Alert";
import { AppHome } from "@/integrations/slack/examples/AppHome";
import { ChannelTabs } from "@/integrations/slack/examples/ChannelTabs";
import { DesktopSplit } from "@/integrations/slack/examples/DesktopSplit";
import { HuddleRow } from "@/integrations/slack/examples/HuddleRow";
import { Huddles } from "@/integrations/slack/examples/Huddles";
import { Plan } from "@/integrations/slack/examples/Plan";
import { ReportModal } from "@/integrations/slack/examples/ReportModal";
import { RouteReport } from "@/integrations/slack/examples/RouteReport";
import { SearchResults } from "@/integrations/slack/examples/SearchResults";
import { SplitView } from "@/integrations/slack/examples/SplitView";
import { Views } from "@/integrations/slack/examples/Views";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import * as x from "@/integrations/slack/foundations/fixtures";
import * as q from "@/integrations/slack/foundations/showcase-fixtures";
import { Context } from "@/integrations/slack/items/thread/Context";
import { MessageActions } from "@/integrations/slack/items/thread/MessageActions";
import { MessageRow } from "@/integrations/slack/items/thread/MessageRow";
import { Name } from "@/integrations/slack/items/thread/Name";
import { ReactionPill } from "@/integrations/slack/items/thread/Reaction";
import { RichList } from "@/integrations/slack/items/thread/RichList";
import { Section } from "@/integrations/slack/items/thread/Section";
import { SystemEvent } from "@/integrations/slack/items/thread/SystemEvent";
import { StopTable } from "@/integrations/slack/items/thread/Table";
import { ThreadHeader } from "@/integrations/slack/items/thread/ThreadHeader";
import s from "@/integrations/slack/foundations/Colors.module.css";

function illustration(
	id: `SL-${number}`,
	section: Piece["section"],
	label: string,
	source: keyof typeof sources,
	render: Piece["render"],
	wide = false,
): Piece {
	return {
		id,
		label,
		section,
		source: sources[source],
		availability: { status: "example" },
		wide,
		render: (register) => (
			<div className={cn(s.root, register === "native" && s.surface)} data-register={register}>
				{render(register)}
			</div>
		),
	};
}

export const more = [
	illustration("SL-136", "brand", "Avatar", "status", () => <Avatar person={x.iza} />),
	illustration("SL-137", "brand", "Reply authors", "thread", () => (
		<AvatarStack members={{ people: x.replies.people }} />
	)),
	illustration("SL-138", "brand", "App badge", "types", () => <Badge kind="App" />),
	illustration("SL-139", "brand", "Display name", "status", () => <Name person={x.iza} />),
	illustration("SL-140", "brand", "Availability", "status", () => <Presence value="Active" />),
	illustration("SL-141", "references", "Unread mentions", "unread", () => <Counter count={3} />),
	illustration("SL-142", "lifecycle", "Scheduled", "schedule", () => <State value="scheduled" />),
	illustration("SL-143", "references", "Timestamp", "display", () => (
		<Timestamp time={q.threadDate} />
	)),
	illustration("SL-144", "references", "Slack Connect reminder", "connect", () => (
		<External organization="Ridge Transit" />
	)),
	illustration("SL-145", "evidence", "Workspace emoji", "custom", () => (
		<Emoji emoji={x.emoji.tram} />
	)),
	illustration("SL-146", "evidence", "Reaction", "count", () => (
		<ReactionPill reaction={x.watching} />
	)),
	illustration("SL-147", "references", "Link", "richText", () => <Link text="River route" />),
	illustration("SL-148", "references", "Search modifier", "search", () => (
		<Modifier filter={q.filters[0]} />
	)),
	illustration("SL-149", "kinds", "Button element", "button", () => <Button label="Open report" />),
	illustration("SL-150", "kinds", "Input block", "input", () => (
		<InputBlock label="Route" placeholder="Enter the route name" />
	)),
	illustration("SL-151", "kinds", "Checkbox option", "choices", () => (
		<Option label="Share in #maps" checked />
	)),
	illustration("SL-152", "kinds", "Task status", "task", () => <Progress status="in_progress" />),
	illustration(
		"SL-153",
		"activities",
		"Message on hover",
		"display",
		(register) => <MessageRow message={x.root} hovered register={register} />,
		true,
	),
	illustration("SL-154", "activities", "Message actions", "display", () => <MessageActions />),
	illustration("SL-155", "evidence", "Thread header", "thread", () => (
		<ThreadHeader channel="maps" />
	)),
	illustration("SL-156", "evidence", "Channel tabs", "tabs", () => (
		<ChannelTabs extra={["Files & links", "Bookmarks", { canvas: "Saved stops" }]} />
	)),
	illustration("SL-157", "activities", "Join message", "channel", () => (
		<SystemEvent name={x.nori.name} action="joined" channel="maps" time="8:50 AM" />
	)),
	illustration("SL-158", "activities", "Activity views", "activity", () => (
		<ActivityViews unread={3} />
	)),
	illustration("SL-159", "activities", "Huddle history", "huddle", () => (
		<HuddleRow record={q.meetings[0]} />
	)),
	illustration("SL-160", "kinds", "Section block", "section", () => (
		<Section text={q.form.summary} fields={q.form.fields} accessory={q.form.picture} />
	)),
	illustration("SL-161", "kinds", "Context block", "context", () => (
		<Context person={x.iza} text="reported a map issue" time="9:04 AM" />
	)),
	illustration("SL-162", "kinds", "Alert block", "alert", () => (
		<Alert level="info" text="This report is visible to everyone in #maps." />
	)),
	illustration("SL-163", "kinds", "Table block", "table", () => <StopTable rows={q.rows} />),
	illustration("SL-164", "kinds", "Rich list", "richText", () => (
		<RichList items={q.steps} variant="ordered" />
	)),
	illustration("SL-165", "kinds", "Plan block", "plan", () => (
		<Plan title="Check the river route" tasks={q.checkRun} />
	)),
	illustration(
		"SL-166",
		"compositions",
		"Channel with open thread",
		"thread",
		(register) => <SplitView conversation={q.conversation} register={register} />,
		true,
	),
	illustration(
		"SL-167",
		"compositions",
		"Create a new view",
		"activity",
		(register) => (
			<Views name="Route updates" filters={["Mentions", "Threads"]} register={register} />
		),
		true,
	),
	illustration(
		"SL-168",
		"compositions",
		"Huddles",
		"huddle",
		(register) => <Huddles records={q.meetings} register={register} />,
		true,
	),
	illustration(
		"SL-169",
		"compositions",
		"Search results",
		"search",
		(register) => (
			<SearchResults
				query="saved stops"
				filters={q.filters}
				results={q.results}
				register={register}
			/>
		),
		true,
	),
	illustration(
		"SL-170",
		"compositions",
		"Workflow message",
		"blocks",
		(register) => <RouteReport report={q.form} register={register} />,
		true,
	),
	illustration(
		"SL-171",
		"compositions",
		"Workflow form",
		"modal",
		(register) => <ReportModal app={x.app} phase="writing" register={register} />,
		true,
	),
	illustration(
		"SL-172",
		"compositions",
		"App Home",
		"home",
		(register) => <AppHome app={x.app} tasks={q.checkRun} rows={q.rows} register={register} />,
		true,
	),
	illustration("SL-173", "lifecycle", "Description missing", "input", (register) => (
		<ReportModal app={x.app} phase="invalid" register={register} />
	)),
	illustration("SL-174", "lifecycle", "Submitting a report", "modal", (register) => (
		<ReportModal app={x.app} phase="sending" register={register} />
	)),
	illustration("SL-175", "lifecycle", "Report sent", "alert", (register) => (
		<ReportModal app={x.app} phase="sent" register={register} />
	)),
	illustration("SL-176", "lifecycle", "Discard changes?", "confirm", (register) => (
		<ReportModal app={x.app} phase="discard" register={register} />
	)),
	illustration(
		"SL-177",
		"activities",
		"Missed huddles",
		"huddle",
		(register) => <Huddles records={q.meetings} view="Missed" register={register} />,
		true,
	),
	illustration(
		"SL-178",
		"activities",
		"Selected message",
		"thread",
		(register) => <MessageRow message={{ ...x.root, selectedThread: true }} register={register} />,
		true,
	),
	illustration("SL-179", "references", "Search with no matches", "search", (register) => (
		<SearchResults query="ferry" filters={q.filters} results={[]} register={register} />
	)),
	illustration("SL-180", "evidence", "Task error", "task", () => (
		<Plan
			title="Reload the route"
			tasks={[{ title: "Load the saved stops", status: "error", details: "The map did not load." }]}
		/>
	)),
	illustration(
		"SL-181",
		"compositions",
		"Dense activity",
		"activity",
		(register) => <ActivityFeed dense items={x.inbox} register={register} />,
		true,
	),
	illustration(
		"SL-182",
		"compositions",
		"Selected notifications",
		"activity",
		(register) => <ActivityFeed dense items={x.selectedInbox} register={register} />,
		true,
	),
	illustration(
		"SL-183",
		"compositions",
		"Desktop split view",
		"thread",
		(register) => <DesktopSplit {...q.desktop} register={register} />,
		true,
	),
	illustration("SL-184", "references", "Message reference", "event", () => (
		<ItemReference {...x.messageTarget} level="short" />
	)),
] satisfies Piece[];
