import { cn } from "cn";
import { ChartNoAxesColumn, Compass, MessageSquareText, Target } from "lucide-react";

import { DocLink } from "@/components/common/DocLink";
import { GitHubIcon, GitLabIcon } from "@/components/icons/brand";

import { HephaestusHolds } from "./Hephaestus";
import { LandingCard } from "./LandingCards";
import styles from "./LandingScenes.module.css";

const BETWEEN_US = [
	{ Icon: MessageSquareText, name: "Our chats in the app", tilt: -1.5 },
	{ Icon: Target, name: "Your goal", tilt: 1.2 },
	{ Icon: Compass, name: "Your Practice profile", tilt: -1 },
];

/** Who can see what, as a small stage: some things stay behind the curtain, some stand in front of it. */
export function LandingPrivateSection() {
	return (
		<section
			aria-labelledby="landing-private-heading"
			className="w-full overflow-x-clip py-20 sm:py-28"
		>
			<div className={styles.wrap}>
				<div className="grid items-end gap-6 lg:grid-cols-2 lg:gap-16">
					<h2 id="landing-private-heading" className={cn(styles.headline, styles.quiet)}>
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
						<ul className="mt-6 flex flex-col gap-4">
							{BETWEEN_US.map(({ Icon, name, tilt }) => (
								<li key={name}>
									<LandingCard tilt={tilt}>
										<p className="flex items-center gap-3 px-4 py-3.5 text-lg font-semibold">
											<Icon className="size-5 text-highlight" aria-hidden="true" />
											{name}
										</p>
									</LandingCard>
								</li>
							))}
						</ul>
					</div>
					<div className={styles.front}>
						<h3 className="text-2xl font-bold tracking-tight">Everyone who can read the work</h3>
						<HephaestusHolds mood="calm" looks="left" className="mt-2">
							<LandingCard tilt={1}>
								<p className="flex items-center gap-3 px-4 pt-10 pb-5 text-lg font-semibold">
									<span className="flex gap-1.5">
										<GitHubIcon className="size-5" />
										<GitLabIcon className="size-5" />
									</span>
									My comments on your change
								</p>
							</LandingCard>
						</HephaestusHolds>
						<p className="mt-6 flex items-start gap-2.5 text-sm leading-relaxed text-muted-foreground">
							<ChartNoAxesColumn className="mt-1 size-4 shrink-0" aria-hidden="true" />
							<span>
								Workspace admins see practice results without names. Each result links to the work,
								and that link can identify you.{" "}
								<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
							</span>
						</p>
					</div>
				</div>
			</div>
		</section>
	);
}
