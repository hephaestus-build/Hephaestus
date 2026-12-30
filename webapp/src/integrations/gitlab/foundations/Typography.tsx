import { GitLabActivity } from "@/integrations/gitlab/components/Activity";
import { Code } from "@/integrations/gitlab/components/Code";
import { Counter } from "@/integrations/gitlab/components/Counter";
import { GitLabLineRange } from "@/integrations/gitlab/components/LineRange";
import { Link } from "@/integrations/gitlab/components/Link";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { Timestamp } from "@/integrations/gitlab/components/Timestamp";
import { sources } from "@/integrations/gitlab/foundations/Lifecycle/catalog";
import * as x from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { FoundationPair as Pair } from "./FoundationPair";
import css from "./Colors.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

export function Typography() {
	return (
		<div className={docs.page}>
			<section className={docs.block}>
				<h2>Type</h2>
				<p>
					GitLab Sans sets the interface. GitLab Mono sets file paths, SHA values, traces and code.
					Use weight 400 for text, 500 for emphasis and 600 for headings. The sizes below use CSS
					pixels at the default text size.
				</p>
				<Pair>
					<div>
						<span className={docs.display}>Projects · 24/32</span>
						<span className={css.title}>Merge requests · 20/24</span>
						<span>Preserve quoted phrases in search · 14/20</span>
						<span className={css.subtle}>Created 3 days ago · 12/16</span>
						<code className={css.code}>src/search/query.ts · 13/20</code>
						<div className={css.row}>
							<Code text="cc784f29" />
							<GitLabLineRange selection={x.testDiff.selection} />
						</div>
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Words and time</h2>
				<p>
					Name the person and the action in an activity entry. Keep the relative time when GitLab
					supplies one. Show the time of a comment in the reader’s time zone when the source gives a
					timestamp. Leave the time out if the source gives neither.
				</p>
				<Pair>
					<div>
						<GitLabActivity event={x.events.auto} register="native" />
						<div className={css.row}>
							<b>{x.remy.name}</b>
							<Timestamp at={x.evidence.facts.at} />
						</div>
						<div className={css.row}>
							<GitLabReference value={{ kind: "mergeRequest", iid: 1024 }} register="native" />
							<span>Changes</span>
							<Counter count={1024} />
						</div>
					</div>
				</Pair>
				<p>
					Keep item numbers and line numbers ungrouped. Format counts with the app’s number format.
				</p>
			</section>
			<section className={docs.block}>
				<h2>Sources</h2>
				<div className={docs.links}>
					<Link href={sources.type}>Pajamas typography</Link>
					<Link href={sources.system}>System notes</Link>
					<Link href="https://www.npmjs.com/package/@gitlab/fonts/v/1.3.1">
						@gitlab/fonts 1.3.1
					</Link>
				</div>
			</section>
		</div>
	);
}
