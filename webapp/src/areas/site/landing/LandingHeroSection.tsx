import { useId } from "react";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { GitHubIcon, GitLabIcon } from "@/components/icons/brand";
import { DocLink } from "@/components/patterns/details/DocLink";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { buttonVariants } from "@/components/ui/button";
import styles from "./LandingIllustration.module.css";

const PROVIDERS = [
	{ name: "GitHub", Icon: GitHubIcon },
	{ name: "GitLab", Icon: GitLabIcon },
];

export function LandingConversation() {
	return (
		<figure className="mx-auto flex w-full max-w-lg flex-col gap-4">
			<figcaption className="flex items-center gap-2 text-sm text-muted-foreground">
				<span className="size-1.5 rounded-full bg-brand" aria-hidden="true" />
				Example conversation
			</figcaption>
			<Bubble variant="muted" align="end" className="max-w-[90%]">
				<BubbleContent>
					<span className="sr-only">You said </span>
					I say yes too quickly. Can we practice pushing back on a deadline?
				</BubbleContent>
			</Bubble>
			<div className="flex items-start gap-3">
				<HephaestusMark size={40} />
				<div className="space-y-1">
					<p className="font-semibold">Hephaestus</p>
					<p>
						I’ll play your teammate. “Can you get the dashboard done today? I promised the customer
						a demo.”
					</p>
				</div>
			</div>
			<Bubble variant="muted" align="end" className="max-w-[90%]">
				<BubbleContent>
					<span className="sr-only">You said </span>
					I can finish the charts today. The filters will take until Friday.{" "}
					<span className="mt-2 block text-muted-foreground">Let’s pause. How did I do?</span>
				</BubbleContent>
			</Bubble>
			<div className={styles.note}>
				<p className="flex items-center gap-2 font-semibold">
					<HephaestusMark size={36} />
					Hephaestus
				</p>
				<p className="mt-2 leading-relaxed">
					You were clear about what you can finish today. Now find out which part the customer needs
					to see.
				</p>
				<p className="mt-2 text-lg font-semibold">How would you ask your teammate?</p>
			</div>
		</figure>
	);
}

export function LandingHeroSection() {
	const headingId = useId();
	const providersId = useId();
	return (
		<section aria-labelledby={headingId} className="w-full bg-background text-foreground">
			<div className="mx-auto w-full max-w-6xl px-4 min-[1200px]:px-0 sm:px-6">
				<div className={styles.stage}>
					<div>
						<p className="text-base font-medium text-muted-foreground">Open source · from TUM</p>
						<h1
							id={headingId}
							className="mt-3 text-4xl type-display text-balance sm:text-5xl lg:text-6xl"
						>
							Your personal <span className={styles.underlined}>AI mentor.</span>
						</h1>
						<p className="mt-7 max-w-xl text-lg leading-relaxed text-pretty sm:text-xl">
							<strong className="mb-2 block">
								Hephaestus gets to know you and helps you grow.
							</strong>{" "}
							Set a goal, talk through a decision, or practice a difficult conversation.
						</p>

						<div className="mt-7 flex flex-col gap-3 sm:flex-row sm:items-center sm:gap-6">
							<DocLink
								doc="conversationExamples"
								className={buttonVariants({
									size: "lg",
									className:
										"w-full no-underline hover:text-primary-foreground hover:no-underline sm:w-auto",
								})}
							>
								What can I ask?
							</DocLink>
							<DocLink doc="firstSteps" className="self-center">
								Run it yourself
							</DocLink>
						</div>
					</div>
					<LandingConversation />
					<div className="lg:col-start-1">
						<p className="text-base text-muted-foreground">
							Ask your team or course for its Hephaestus address to sign in.
						</p>

						<div className="mt-6 flex flex-wrap items-center gap-x-5 gap-y-2 text-base text-muted-foreground">
							<p id={providersId}>Works with</p>
							<ul
								aria-labelledby={providersId}
								className="flex flex-wrap items-center gap-x-4 gap-y-2 font-medium text-foreground"
							>
								{PROVIDERS.map(({ name, Icon }) => (
									<li key={name} className="inline-flex items-center gap-1.5">
										<Icon className="size-4" />
										{name}
									</li>
								))}
							</ul>
						</div>
					</div>
				</div>
			</div>
		</section>
	);
}
