import preview from "#.storybook/preview";
import { Link } from "@/integrations/gitlab/components/Link";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { sources } from "@/integrations/gitlab/foundations/Lifecycle/catalog";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { Brand } from "./Brand";
import { FoundationPair as Pair } from "./FoundationPair";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

/** Use the full GitLab logo when you introduce the source of a reference. */
const meta = preview.meta({
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component: "Use the full GitLab logo when you introduce the source of a reference.",
			},
		},
	},
});
export const Default = meta.story({ render: () => <BrandGuide /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-01" />,
});

function BrandGuide() {
	return (
		<div className={docs.page}>
			<section className={docs.block}>
				<h2>Full logo</h2>
				<p>
					Show the full logo when you introduce GitLab. Use the Tanuki alone once readers know which
					tool it represents.
				</p>
				<GuideSample id="GL-01" />
			</section>
			<section className={docs.block}>
				<h2>Clear space</h2>
				<p>
					Leave at least the height of the lowercase “a” in the wordmark on all four sides. Keep
					text and borders outside that space.
				</p>
				<Pair>
					<div>
						<div className={docs.lockup}>
							<Brand register="native" />
						</div>
						<div className={docs.lockup}>
							<Mark size={36} aria-hidden={false} />
						</div>
					</div>
				</Pair>
				<p>
					Keep the Tanuki in its original colors. Use the dark wordmark on light surfaces and the
					white wordmark on dark surfaces. Keep the proportions and orientation of the artwork.
				</p>
			</section>

			<section className={docs.block}>
				<h2>Sources</h2>
				<div className={docs.links}>
					<Link href={sources.tanuki}>Tanuki</Link>
				</div>
			</section>
		</div>
	);
}
