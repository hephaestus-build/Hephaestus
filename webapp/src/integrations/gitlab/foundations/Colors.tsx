import { Link } from "@/integrations/gitlab/components/Link";
import { sources } from "@/integrations/gitlab/foundations/Lifecycle/catalog";
import { FoundationPair as Pair } from "./FoundationPair";
import css from "./Colors.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

const surfaces = [
	["bg", "Surface"],
	["subtle", "Subtle surface"],
	["strong", "Strong surface"],
	["border", "Border"],
	["heading", "Heading"],
	["text", "Body"],
	["meta", "Secondary text"],
	["link", "Link"],
	["focus", "Focus ring"],
	["add", "Added line"],
	["remove", "Removed line"],
	["select", "Line selection"],
	["feedback-info", "Information"],
	["added", "Added number"],
	["deleted", "Deleted number"],
] as const;

export function Colors() {
	return (
		<div className={docs.page}>
			<section className={docs.block}>
				<h2>Color roles</h2>
				<p>
					Green marks open work and passed jobs. A merge turns blue. A closed merge request turns
					red. An issue that closes turns blue. Read the text or the icon to tell these states
					apart.
				</p>
				<Pair>
					<div className={docs.swatches}>
						{surfaces.map(([key, label]) => (
							<div className={css.stack} key={key}>
								<div className={docs.swatch} style={{ "--sample": `var(--gl-${key})` }} />
								<span>{label}</span>
								<code className={css.subtle}>--gl-{key}</code>
							</div>
						))}
					</div>
				</Pair>
				<p>
					Labels use the project color. The text switches between black and white to keep a contrast
					ratio of at least 4.5 to 1. A label with an invalid color uses the neutral border and
					text.
				</p>
			</section>
			<section className={docs.block}>
				<h2>Sources</h2>
				<div className={docs.links}>
					<Link href={sources.badge}>Badges</Link>
					<Link href={sources.statusBadge}>Status badges</Link>
					<Link href="https://www.npmjs.com/package/@gitlab/ui/v/107.0.0">@gitlab/ui 107.0.0</Link>
				</div>
			</section>
		</div>
	);
}
