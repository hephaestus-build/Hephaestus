import { cn } from "cn";
import { Compass, MessageSquareText, Target } from "lucide-react";

import { DocLink } from "@/components/common/DocLink";
import { GitHubIcon, GitLabIcon } from "@/components/icons/brand";

import { Hephaestus, HephaestusHand } from "./Hephaestus";
import { LandingCard } from "./LandingCards";
import styles from "./LandingPrivateSection.module.css";
import section from "./LandingSection.module.css";

const BETWEEN_US = [
	{
		Icon: MessageSquareText,
		name: "Our chats in the app",
		shows: "My first talk is tomorrow. How do I open with the booking bug?",
		tilt: -1,
	},
	{
		Icon: Target,
		name: "Your goal",
		shows: "Telling stories people remember on the way home.",
		tilt: 1,
	},
	{
		Icon: Compass,
		name: "Your Practice profile",
		shows: "You mentioned both windows, so a teammate can try the same steps.",
		tilt: -1,
	},
];

/** Who can see what, as a small stage: some things stay behind the curtain, some stand in front of it. */
export function LandingPrivateSection() {
	return (
		<section
			aria-labelledby="landing-private-heading"
			className="w-full overflow-x-clip py-20 sm:py-28"
		>
			<div className={section.wrap}>
				<div className="grid items-end gap-6 lg:grid-cols-2 lg:gap-16">
					<h2 id="landing-private-heading" className={cn(section.headline, section.quiet)}>
						You can talk to me in private.
					</h2>
					<p className="max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
						Your teammates and workspace admins cannot read our chats in the app. Anyone who can
						read a pull or merge request can see the comments I post there.
					</p>
				</div>
				<div className={cn(styles.stage, "mt-12")}>
					<div className={cn(styles.curtain, "on-brand")}>
						<h3 className="text-2xl font-bold tracking-tight">Only you can open</h3>
						<ul className="mt-7 flex flex-col gap-5">
							{BETWEEN_US.map(({ Icon, name, shows, tilt }) => (
								<li key={name}>
									<LandingCard tilt={tilt}>
										<div className="flex items-start gap-3 px-4 py-3.5">
											<Icon className="mt-1 size-5 shrink-0 text-highlight" aria-hidden="true" />
											<div>
												<p className="text-lg font-semibold">{name}</p>
												<p className="text-base leading-snug text-muted-foreground">“{shows}”</p>
											</div>
										</div>
									</LandingCard>
								</li>
							))}
						</ul>
					</div>
					<span className={styles.peeks}>
						<Hephaestus mood="curious" looks="right" stands={false} follows />
						<HephaestusHand side="left" />
					</span>
					<div className={styles.front}>
						<h3 className="text-2xl font-bold tracking-tight text-balance">
							Visible to anyone who can see your change
						</h3>
						<LandingCard tilt={1} className="mt-7">
							<div className="flex items-start gap-3 px-4 py-3.5">
								<span className="mt-1 flex shrink-0 flex-col gap-1.5">
									<GitHubIcon className="size-5" />
									<GitLabIcon className="size-5" />
								</span>
								<div>
									<p className="text-lg font-semibold">Comments I post on your change</p>
									<p className="text-base leading-snug text-muted-foreground">
										“I’d turn your bug report into a test.”
									</p>
								</div>
							</div>
						</LandingCard>
						<p className="mt-7 text-sm leading-relaxed text-pretty text-muted-foreground">
							Workspace admins can see whether I delivered feedback to your Practice profile. The
							status leaves out your name, but the linked work can identify you.{" "}
							<DocLink doc="whoCanSeeWhat" className="whitespace-nowrap">
								Who can see what
							</DocLink>
						</p>
					</div>
				</div>
			</div>
		</section>
	);
}
