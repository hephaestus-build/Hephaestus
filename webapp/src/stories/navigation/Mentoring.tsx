import { Lightbulb, NotebookPen, UserRound } from "lucide-react";
import { useId, useState } from "react";
import type { PersonalGoal } from "@/api/types.gen";
import { ConversationComposer } from "@/areas/mentor/conversation/ConversationComposer";
import { GoalEditor } from "@/areas/work/our-work/GoalEditor";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { ReviewIcon } from "@/components/icons/concept-icons";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Textarea } from "@/components/ui/textarea";
import { formatDate } from "@/lib/dates";
import { hasText } from "@/lib/text";
import { daysBefore } from "@/stories/story-clock";
import { Back, Jump, useJourney, type Page } from "./journey";

function GoalSummary({
	words,
	workspaceName,
	onEdit,
}: {
	words?: string;
	workspaceName?: string;
	onEdit: () => void;
}) {
	const saved = hasText(words);
	return (
		<div className="flex items-baseline justify-between gap-2 text-sm">
			<p className={saved ? "wrap-anywhere" : "text-muted-foreground"}>
				{saved ? words : "What do you want to get better at?"}
				{saved && hasText(workspaceName) && (
					<span className="ms-2 text-xs text-muted-foreground">{workspaceName}</span>
				)}
			</p>
			<Button size="sm" variant={saved ? "ghost" : "outline"} onClick={onEdit}>
				{saved ? "Edit" : "Set a goal"}
			</Button>
		</div>
	);
}

const initialNote = "You were trying to find the approver.";
export function useProfile(first: boolean) {
	const [goal, setGoal] = useState<PersonalGoal>(
		first
			? { revision: 0 }
			: {
					revision: 1,
					words: "I want a decision in one reply.",
					usedIn: { workspaceSlug: "atlas", workspaceName: "Atlas" },
				},
	);
	const [note, setNote] = useState<string | undefined>(initialNote);
	const [enabled, setEnabled] = useState(true);
	const [messages, setMessages] = useState<string[]>([]);
	return { goal, setGoal, note, setNote, enabled, setEnabled, messages, setMessages };
}
type ProfileState = ReturnType<typeof useProfile>;

function Note({ profile }: { profile: ProfileState }) {
	const { note, setNote } = profile;
	const id = useId();
	const [draft, setDraft] = useState<string>();
	if (note === undefined) {
		return null;
	}
	if (draft !== undefined) {
		return (
			<form
				className="grid gap-2"
				onSubmit={(event) => {
					event.preventDefault();
					setNote(draft.trim());
					setDraft(undefined);
				}}
			>
				<label htmlFor={id} className="font-medium">
					What should the note say?
					<Textarea
						id={id}
						value={draft}
						required
						maxLength={500}
						onChange={(event) => setDraft(event.currentTarget.value)}
					/>
				</label>
				<div className="flex flex-wrap gap-2">
					<Button type="submit" size="sm" disabled={!draft.trim()}>
						Save correction
					</Button>
					<Button variant="outline" size="sm" onClick={() => setDraft(undefined)}>
						Cancel
					</Button>
				</div>
			</form>
		);
	}
	return (
		<div className="space-y-2 wrap-anywhere">
			<p>{note}</p>
			<p className="text-xs text-muted-foreground">
				{note === initialNote ? "From your conversation" : "Corrected by you"} ·{" "}
				{formatDate(daysBefore(note === initialNote ? 2 : 0))}
			</p>
			<div className="flex gap-2">
				<Button variant="outline" size="sm" onClick={() => setDraft(note)}>
					Correct
				</Button>
				<Button variant="ghost" size="sm" onClick={() => setNote(undefined)}>
					Delete note
				</Button>
			</div>
		</div>
	);
}
export function Mentoring({
	page,
	profile,
	first,
}: {
	page: Page;
	profile: ProfileState;
	first: boolean;
}) {
	const { workspace, admin, go, back, previous } = useJourney();
	const { goal, setGoal, note, enabled, setEnabled, messages, setMessages } = profile;
	const suggestion =
		note === initialNote
			? "Check who can approve before writing."
			: "How could you record the decision and who owns it?";
	const resume = <Button onClick={() => go("Ask Hephaestus")}>Ask Hephaestus</Button>;
	const example = !first && workspace === "Atlas";
	const hasNote = example && enabled && note !== undefined;
	const header = (
		<PageHeader
			title={page}
			back={<Back />}
			description={page === "Profile" ? "Private to you" : workspace}
		/>
	);
	if (page === "Goal") {
		return (
			<PageLayout width="reading">
				{header}
				<GoalEditor
					state={{
						status: "ready",
						goal,
						workspaces: workspace
							? [{ workspaceSlug: workspace.toLowerCase(), workspaceName: workspace }]
							: [],
					}}
					onSave={(revision, words, slug) => {
						setGoal({
							revision: revision + 1,
							words,
							usedIn:
								slug === undefined ? undefined : { workspaceSlug: slug, workspaceName: workspace },
						});
						back();
					}}
					onForget={(revision) => {
						setGoal({ revision: revision + 1 });
						back();
					}}
				/>
			</PageLayout>
		);
	}
	if (page === "Profile") {
		return (
			<PageLayout width="reading">
				{header}
				<Section title="In your words">
					<GoalSummary
						words={goal.words}
						workspaceName={goal.usedIn?.workspaceName}
						onEdit={() => go("Goal")}
					/>
				</Section>
				{example && (
					<Section
						title="Atlas"
						description="Only your private answers in Atlas can use these notes."
					>
						<DescriptionList>
							<DescriptionListRow label="You" icon={<UserRound />}>
								“I asked Mira. It still took three reminders.”
								<p className="mt-1 text-xs text-muted-foreground">
									Conversation · {formatDate(daysBefore(3))}
								</p>
							</DescriptionListRow>
							<DescriptionListRow label="Review" icon={<ReviewIcon />}>
								<p>The update names the decision.</p>
								<Jump to="Review result">PR 38 · Read the evidence</Jump>
							</DescriptionListRow>
							{hasNote && (
								<DescriptionListRow label="Mentor note" icon={<NotebookPen />}>
									<Note profile={profile} />
								</DescriptionListRow>
							)}
							{hasNote && (
								<DescriptionListRow label="Suggested next step" icon={<Lightbulb />}>
									<p>{suggestion}</p>
									<Jump to="Ask Hephaestus">Resume privately</Jump>
								</DescriptionListRow>
							)}
						</DescriptionList>
						<div>
							<Button variant="ghost" size="sm" onClick={() => setEnabled(!enabled)}>
								{enabled ? "Turn off notes" : "Turn on notes"}
							</Button>
						</div>
					</Section>
				)}
				{!example && (
					<p className="text-sm text-muted-foreground">
						Your examples will appear here when you have work to revisit.
					</p>
				)}
			</PageLayout>
		);
	}
	if (page === "Ask Hephaestus") {
		return (
			<PageLayout width="reading">
				{header}
				<Section title="Private conversation">
					{example && <p>How can I get a decision in one reply?</p>}
					{messages.map((message, index) => (
						<p key={index} className="rounded-lg bg-muted p-3 wrap-anywhere">
							{message}
						</p>
					))}
					<div className="flex items-start gap-3">
						<HephaestusMark size={24} />
						<p>{hasNote ? suggestion : "What would you like to try?"}</p>
					</div>
					<ConversationComposer
						label="Your message"
						placeholder="Ask Hephaestus"
						onSend={(text) => setMessages([...messages, text])}
					/>
				</Section>
			</PageLayout>
		);
	}
	if (page === "Introduction" || page === "Workspace setup") {
		return (
			<PageLayout width="reading">
				{header}
				{page === "Introduction" ? (
					<Section title={`Welcome to ${workspace}`}>
						<p>Start with a change you’re working on. Ask a question or read a practice guide.</p>
						<Jump to="Practices">Browse guides</Jump>
					</Section>
				) : (
					<Section title="Feedback and plans">
						<p>Atlas sends feedback on the work. Members choose their own milestones.</p>
						<Jump to="Settings">Review settings</Jump>
					</Section>
				)}
			</PageLayout>
		);
	}
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Mentoring"
				back={previous ? <Back /> : undefined}
				description={`Private to you in ${workspace}`}
				actions={
					admin ? (
						<Button variant="outline" onClick={() => go("Workspace setup")}>
							Workspace setup
						</Button>
					) : undefined
				}
			/>
			{example ? (
				<>
					<Section title="Continue your conversation" description={formatDate(daysBefore(2))}>
						<div className="flex items-start gap-3">
							<HephaestusMark size={28} />
							<div className="space-y-2">
								<p className="font-medium">Getting a decision in one reply</p>
								{hasNote && <p>{suggestion}</p>}
							</div>
						</div>
						<div className="flex flex-wrap items-center gap-4">
							{resume}
							{hasNote && <Jump to="Profile">Why this suggestion?</Jump>}
						</div>
					</Section>
					{hasNote && (
						<Section title="Mentor note" size="sm">
							<Note profile={profile} />
						</Section>
					)}
					<Section title="From your work" description={formatDate(daysBefore(4))}>
						<Jump to="Review result">PR 38 · Document the release decision</Jump>
						<p className="text-sm">The update names the decision.</p>
					</Section>
				</>
			) : (
				<Section title="What would you like to try?">
					<div className="flex flex-wrap items-center gap-4">
						{resume}
						<Jump to="Introduction">Introduction to {workspace}</Jump>
					</div>
				</Section>
			)}
		</PageLayout>
	);
}
