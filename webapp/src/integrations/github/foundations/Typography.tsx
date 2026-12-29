import { cn } from "cn";
import { Code } from "@/integrations/github/components/Code";
import { Counter } from "@/integrations/github/components/Counter";
import { Link } from "@/integrations/github/components/Link";
import { GitHubReference, GitHubBranch } from "@/integrations/github/components/Reference";
import { State } from "@/integrations/github/components/State";
import { issueReasons, checks } from "@/integrations/github/components/states";
import { Timestamp } from "@/integrations/github/components/Timestamp";
import { hoursBefore, daysBefore, minutesBefore } from "@/stories/story-clock";
import { sources } from "./sources";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

const sizes = [
	["Pull requests", "display", "32 / 40", "medium"],
	["Conversation", "title", "20 / 30", "heavy"],
	["Keep late ferries on the board", "heading", "16 / 24", "heavy"],
	["The first boat leaves at 03:00.", "body", "14 / 21", "normal"],
	["Opened 2 hours ago", "caption", "12 / 18", "normal"],
] as const;
export function Typography() {
	const asOf = minutesBefore(0);
	return (
		<div className={cn(s.base, g.guide)}>
			<p>Use the system font for conversation and monospace for code, branches and commit IDs.</p>
			<section className={s.stack}>
				<h2>Type</h2>
				<p>
					The system font stack uses regular (400), medium (500) and semibold (600) weights. Each
					pair shows the size and line height in pixels at the default text size.
				</p>
				<div className={cn(s.stack, g.card)}>
					{sizes.map(([label, token, measure, weight]) => (
						<div key={token} className={s.group}>
							<span
								className={g.font}
								style={{
									"--size": `var(--gh-${token})`,
									"--leading": token === "display" ? "var(--gh-tight)" : "var(--gh-leading)",
									"--weight": `var(--gh-${weight})`,
								}}
							>
								{label}
							</span>
							<code className={cn(s.end, s.muted)}>{measure}</code>
						</div>
					))}
					<div className={s.group}>
						<Code text="serviceDay(hour)" />
						<GitHubBranch name="fix/night-ferry" />
						<GitHubReference place={{ kind: "commit", sha: "8e9176a" }} />
						<code className={cn(s.end, s.muted)}>Monospace</code>
					</div>
				</div>
			</section>
			<p>
				Use a number within one repository. Add the owner and repository when a reader could mistake
				one issue for another.
			</p>
			<section className={s.stack}>
				<h2>Words and time</h2>
				<div className={s.group}>
					{Object.values(issueReasons).map((state) => (
						<State state={state} key={state.label} />
					))}
				</div>
				<p>
					Use the reason from GitHub when it is available. If only the closed state is available,
					show “Closed”.
				</p>
				<div className={s.group}>
					{[checks.EXPECTED, checks.IN_PROGRESS, checks.SUCCESS, checks.FAILURE].map((state) => (
						<State key={state.label} state={state} />
					))}
				</div>
				<p>
					A required check can be expected before it reports anything. A successful check alone
					cannot tell you whether the reviewers approved the change.
				</p>
				<div className={cn(s.stack, g.card)}>
					{[minutesBefore(13), hoursBefore(2), daysBefore(1), daysBefore(76)].map((at) => (
						<div key={at.getTime()} className={s.group}>
							<Timestamp at={at} asOf={asOf} />
							<span className={s.end}>
								<Timestamp register="compact" at={at} asOf={asOf} />
							</span>
						</div>
					))}
					<div className={cn(g.rule, s.group)}>
						Issues <Counter count={1608} />
						<GitHubReference place={{ kind: "number", number: 1608 }} />
					</div>
				</div>
				<p>
					Compact views shorten elapsed time. The exact UTC time stays with the excerpt. Large
					counts use commas. Issue numbers keep their original digits.
				</p>
			</section>
			<div className={s.group}>
				<Link text="Typography" href={sources.type} />
				<Link
					text="Primer CSS 22.3.5"
					href="https://github.com/primer/css/tree/149fefd5956eb4955dc3c509f6b3e8c6a5861794/src"
				/>
				<Link text="Relative time" href={sources.time} />
				<Link text="References" href={sources.refs} />
			</div>
		</div>
	);
}
