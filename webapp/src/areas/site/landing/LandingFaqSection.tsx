import { cn } from "cn";

import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";

import type { StyleWithCustomProperties } from "./custom-properties";
import { Hephaestus } from "./Hephaestus";
import section from "./LandingSection.module.css";

const faqItems = [
	{
		key: "reviews",
		q: "What do you review?",
		a: "I can review your pull or merge requests, issues and code reviews. I can also review your documents in connected Outline collections and your messages in monitored Slack channels.",
	},
	{
		key: "feedback-location",
		q: "Where will I find your feedback?",
		a: "Look on your Practice profile or ask me in the app. If your workspace allows it, I can also comment on your pull or merge requests.",
	},
	{
		key: "disagree",
		q: "What if I disagree?",
		a: "Ask me to show you an example. In the app, you can select Disagree and leave a private note.",
	},
	{
		// The release owner compares this answer with the privacy page (release-management.mdx).
		key: "who-sees-feedback",
		q: "Who sees my feedback?",
		a: "My feedback is about your work, without scores, grades or ranks. The feedback on your Practice profile stays private. Workspace admins see practice results without names. Each result links to the work, and that link can identify you. They can also read comments I prepared for that work, including some unpublished ones. Our conversation stays out of workspace admin pages. Instance admins cannot open your pages, your Practice profile or our conversation. They see a question from our conversation only when you share it with support. They can export the security log of sign-ins and, if you allowed research use, a research dataset under a code instead of your name. They can also export scan reports that quote repository files. Your instance operator can reach stored data to run the service and answer privacy requests. A comment on the work is visible to everyone who can see that work.",
	},
	{
		key: "goal",
		q: "What do you do with my goal?",
		a: "I save it in Our work, where only you can see it. For now, I keep it separate from my answers and reviews.",
	},
	{
		key: "support",
		q: "What can I share with support?",
		a: "You can share a question and my answers with an instance admin for seven days. You can stop sharing sooner.",
	},
	{
		key: "project-data",
		q: "What project information can you use?",
		a: "Your workspace admin chooses repositories, Slack channels and Outline collections. You can turn off my use of your Slack channel messages.",
	},
	{
		key: "ai-models",
		q: "Who chooses the AI?",
		a: "Your workspace admin chooses the models. I can answer when a model matches your AI choice.",
	},
	{
		key: "no-ai",
		q: "Can I turn AI off?",
		a: "Yes. Choose No AI to stop new answers, reviews of your work and feedback about it.",
	},
	{
		key: "cost",
		q: "What does it cost?",
		a: "Hephaestus is free under the MIT license. If you host it, you pay for hosting and the AI you use.",
	},
];

export function LandingFaqSection() {
	return (
		<section id="faq" aria-labelledby="landing-faq-heading" className="w-full py-20 sm:py-28">
			<div
				className={cn(section.wrap, "grid gap-10 lg:grid-cols-[1fr_1.15fr] lg:gap-16")}
				style={{ "--figure": "11rem" } satisfies StyleWithCustomProperties}
			>
				<div>
					<h2 id="landing-faq-heading" className={cn(section.headline, section.quiet)}>
						What else would you like to know?
					</h2>
					<div className="mt-10 hidden lg:block">
						<Hephaestus mood="curious" looks="right" follows />
					</div>
				</div>
				<Accordion className="w-full">
					{faqItems.map((item) => (
						<AccordionItem key={item.key} value={item.key}>
							<AccordionTrigger className="items-center py-4 text-left text-lg font-medium">
								{item.q}
							</AccordionTrigger>
							<AccordionContent className="text-base leading-relaxed text-muted-foreground">
								{item.a}
							</AccordionContent>
						</AccordionItem>
					))}
				</Accordion>
			</div>
		</section>
	);
}
