import { Badge } from "@/integrations/outline/components/Badge";
import { Button } from "@/integrations/outline/components/Button";
import { KeyboardShortcut } from "@/integrations/outline/components/KeyboardShortcut";
import { Switch } from "@/integrations/outline/components/Switch";
import { Text } from "@/integrations/outline/components/Text";
import { RevisionCommands } from "@/integrations/outline/items/document/EditorChrome";
import { RevisionDiff } from "@/integrations/outline/items/document/RevisionHistory";
import { Stateful } from "@/stories/stateful";
import { after, change } from "./fixtures";
import { Publish } from "./glyphs";
import { Example, Guide } from "./Guide";
import { parts } from "./parts";
import styles from "./Catalogue.module.css";

const radii = [
	[1, "Highlight"],
	[3, "Key"],
	[4, "Field"],
	[6, "Button"],
	[8, "Badge"],
	[22, "Touch button"],
] as const;
const steps = [2, 4, 6, 8, 12, 16, 24, 32, 44];

export function SpacingAndShape() {
	return (
		<Guide
			readings={[
				["Buttons", parts.Button.source],
				["Switches", parts.Switch.source],
				["Sidebar", parts.WorkspaceSidebar.source],
			]}
		>
			<p>
				A command uses 4 px next to its icon and 8 px at the other edge. Pinned pages have an 8 px
				column gap and a 12 px row gap. Buttons are 32 px high on desktop and 44 px on touch phones.
			</p>
			<Example part="Button" label="Spacing and control heights in pixels">
				<div className={styles.steps}>
					{steps.map((value) => (
						<div key={value}>
							<span aria-hidden style={{ "--sample-width": `${value}px` }} />
							{value}
						</div>
					))}
				</div>
				<div className={styles.actions}>
					<Button label="Publish" icon={Publish} disclosure />
					<Button label="Cancel" tone="neutral" />
					<Badge>Draft</Badge>
					<KeyboardShortcut keys="⌘ K" />
				</div>
			</Example>
			<h3>Borders and radius</h3>
			<p>
				A 1 px rule separates groups. The neutral badge uses its text color for the border. A draft
				in the sidebar uses a 1.5 px dashed border.
			</p>
			<Example part="Badge" label="Corner radius in pixels">
				<div className={styles.shapes}>
					{radii.map(([radius, label]) => (
						<div key={radius}>
							<span style={{ "--sample-radius": `${radius}px` }}>{radius}</span>
							{label}
						</div>
					))}
				</div>
				<div className={styles.actions}>
					<Badge>Draft</Badge>
					<Badge tone="primary">Owner</Badge>
					<Badge tone="yellow">Guest</Badge>
				</div>
			</Example>
			<h3>Elevation</h3>
			<p>
				A primary button casts a shadow 1 px below the edge with 2 px blur. A menu adds a 1 px ring
				and two shadows. The longer shadow has 40 px blur on white and 16 px on charcoal.
			</p>
			<Example part="RevisionCommands" label="Flat page, raised button and floating menu">
				<div className={styles.actions}>
					<Text>Page</Text>
					<Button label="Restore" tone="neutral" />
				</div>
				<div className={styles.elevated}>
					<RevisionCommands />
				</div>
			</Example>
			<h3>Motion</h3>
			<p>
				The switch changes color in 200 ms. Its thumb grows 3 px on hover. The button background
				changes over 200 ms with an ease-out curve. Reduced motion removes transitions here.
			</p>
			<Example part="Switch" label="Use Tab to reach a switch and Space to change it">
				<Stateful<boolean> initial>
					{(checked, setChecked) => (
						<>
							<div className={styles.actions}>
								<Switch label="Highlight changes" checked={checked} onChange={setChecked} />
								<Text size="small">Highlight changes</Text>
							</div>
							{checked ? <RevisionDiff change={change} /> : <p>{after}</p>}
						</>
					)}
				</Stateful>
			</Example>
			<p>
				Only controls with local actions receive keyboard focus. The switches change the examples on
				this page.
			</p>
		</Guide>
	);
}
