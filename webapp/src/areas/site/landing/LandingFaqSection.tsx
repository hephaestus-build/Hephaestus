import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";

const faqItems = [
	{
		key: "ai-mentor",
		q: "What does an AI mentor do?",
		a: "You can tell Hephaestus what you want to get better at. In the app, you can weigh a decision, rehearse a conversation and come back later to discuss how it went. You choose which workspace can use your goal in private answers.",
	},
	{
		key: "audiences",
		q: "Who is Hephaestus for?",
		a: "People learning through software projects, from students working on their first team project to experienced developers taking on a new role. Team leads, mentors and educators can use a workspace where a workspace admin chooses the practices. Operators can run Hephaestus on one Linux host or a Kubernetes cluster with the Helm chart.",
	},
	{
		key: "practice-feedback",
		q: "What is practice feedback?",
		a: "It is feedback on how you apply a way of working your team agrees on, such as writing an issue someone can act on or testing a change. When a review finds a problem it can point to, Hephaestus can show the evidence and suggest a next step. A review can also finish without sending feedback.",
	},
	{
		key: "code-review",
		q: "How does Hephaestus work with code review?",
		a: "Hephaestus can comment on the practices behind the work, next to your reviewers’ comments. You decide what to do with each piece of feedback: fix the work, ask why, or disagree. Merge decisions stay with your reviewers.",
	},
	{
		key: "feedback-location",
		q: "Where does feedback appear?",
		a: "It can appear on the work itself, on your Practices page, or in a conversation with Hephaestus. A copy on the work appears only while a workspace admin keeps Post on the work on. Admins choose which repositories are connected. Ask about your own work in the app. In Slack, you can ask about your team’s practices.",
	},
	{
		key: "who-sees-feedback",
		q: "Who sees my feedback?",
		a: "Feedback describes your work and how to improve it, without scores, grades or ranks. Your Practices page shows you the full feedback. Workspace admins see practice results without names. Each result links to the work, and that link can identify you. Your conversation with Hephaestus stays out of workspace admin pages. Instance admins cannot open your pages, your Practices page or your conversation. They can export the security log of sign-ins and, if you allowed research use, a research dataset under a code instead of your name. They can also export reports of repository reviews that quote repository files. Your instance operator can reach stored data to run the service and answer privacy requests. Feedback on the work is visible to everyone who can see that work, like any review comment.",
	},
	{
		key: "conversation",
		q: "What can I ask Hephaestus?",
		a: "Try “What could go wrong if we release today?” or “Play a customer in a hurry so I can practice explaining the delay.” You can also ask why a suggestion matters or add context Hephaestus missed. Hephaestus draws on your recent project activity, the feedback you have received, and selected Outline documents. Hephaestus can use new messages in monitored Slack channels, and you can turn off use of your channel messages. Hephaestus answers when your workspace has a model that fits your AI choice.",
	},
	{
		key: "project-data",
		q: "What project data can Hephaestus use?",
		a: "Workspace admins choose which repositories, Slack channels, and Outline collections to connect. Each member chooses which AI may answer their questions to Hephaestus: In-house, Cloud or No AI. The choice applies in every workspace. Hephaestus does not review the work of a member who chose No AI. You can turn off use of your Slack channel messages. Check the privacy information published by your instance operator for provider terms.",
	},
	{
		key: "ai-limitations",
		q: "How can I check the feedback?",
		a: "AI writes the feedback and can make mistakes. Check the evidence it cites, ask a follow-up, or disagree and say why.",
	},
	{
		key: "cost",
		q: "What does it cost?",
		a: "Hephaestus itself is free and MIT-licensed. If you run it yourself you pay your own AI provider, and your hosting costs. The instance admin can set a monthly budget for shared models in each workspace. The workspace admin can set a cap for the workspace’s own provider.",
	},
	{
		key: "access",
		q: "How can I use Hephaestus?",
		a: "Run it on your own Linux host or Kubernetes cluster with the Helm chart, or sign in at the address your course or team gives you.",
	},
];

export function LandingFaqSection() {
	return (
		<section id="faq" aria-labelledby="landing-faq-heading" className="w-full py-10 sm:py-14">
			<div className="mx-auto grid w-full max-w-6xl gap-10 px-4 min-[1200px]:px-0 sm:px-6 lg:grid-cols-[0.7fr_1.3fr] lg:gap-16">
				<div>
					<h2 id="landing-faq-heading" className="text-3xl type-display text-balance sm:text-4xl">
						Frequently asked questions
					</h2>
					<p className="mt-4 max-w-md text-muted-foreground">
						How to work with Hephaestus, what it can see and who can see your work.
					</p>
				</div>

				<div>
					<Accordion className="w-full">
						{faqItems.map((item) => (
							<AccordionItem key={item.key} value={item.key}>
								<AccordionTrigger className="text-left font-medium">{item.q}</AccordionTrigger>
								<AccordionContent className="text-muted-foreground">{item.a}</AccordionContent>
							</AccordionItem>
						))}
					</Accordion>
				</div>
			</div>
		</section>
	);
}
