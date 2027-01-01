import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { InlineLink } from "@/components/ui/inline-link";

const guides = {
	start: "How to build here",
	review: "What to review",
	foundations: "Foundations",
	library: "Component library",
	workflows: "Workflows",
};

/** Cross-links work in full-screen docs as well as in the Storybook manager. */
export function GuideHeader({ page }: { page: keyof typeof guides }) {
	return (
		<header className="flex flex-wrap items-center justify-between gap-4">
			<div className="flex min-w-0 items-center gap-3">
				<HephaestusMark size={44} />
				<div>
					<p className="text-sm font-medium text-muted-foreground">Hephaestus design system</p>
					<h1 className="text-xl type-display sm:text-2xl">{guides[page]}</h1>
				</div>
			</div>
			<nav
				aria-label="Design system"
				className="flex flex-wrap items-center gap-x-5 gap-y-2 text-sm"
			>
				{Object.entries(guides)
					.filter(([id]) => id !== page)
					.map(([id, label]) => (
						<InlineLink
							key={id}
							href={`./?path=/docs/design-system-${id}--docs`}
							target="_top"
							tone="action"
						>
							{label}
						</InlineLink>
					))}
			</nav>
		</header>
	);
}
