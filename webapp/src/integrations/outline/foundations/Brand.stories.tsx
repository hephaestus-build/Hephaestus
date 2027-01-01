import preview from "#.storybook/preview";
import { Mark } from "@/integrations/outline/components/Mark";
import { Surface } from "@/integrations/outline/components/Surface";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { Brand } from "./Brand";
import { examples } from "./component-fixtures";
import { Guide } from "./Guide";
import { parts } from "./parts";
import styles from "./Catalogue.module.css";

const meta = preview.meta({
	component: Brand,
	args: examples.Brand,
	decorators: [
		(Story) => (
			<Guide
				readings={[
					["Outline mark", parts.Mark.source],
					["Website logo", parts.Brand.source],
				]}
			>
				<p>
					Use the Outline mark and name to identify the source of a document. Keep the workspace
					logo and collection icon separate.
				</p>
				<Story />
				<h3>Clear space</h3>
				<p>
					The artwork is 16 units wide and 20 units high in a 24-unit square. Keep the 4 units on
					each side and 2 above and below for inline use. Use the close crop only in a frame that
					supplies its own spacing.
				</p>
				<ReviewFrame id={parts.Mark.id} label="Inline mark and close crop">
					<Surface register="native">
						<div className={styles.actions}>
							<span className={styles.markBox}>
								<Mark size={48} aria-label="Inline mark" />
							</span>
							<span className={styles.markBox}>
								<Mark cover size={40} aria-label="Close crop" />
							</span>
						</div>
					</Surface>
				</ReviewFrame>
				<p>
					The mark inherits the text color. Give it an accessible name when it stands alone. Hide it
					from assistive technology when the name is beside it.
				</p>
				<p>
					The measurements come from Outline 1.14.1 and the public guide. The examples use fictional
					people, documents and addresses.
				</p>
			</Guide>
		),
	],
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
