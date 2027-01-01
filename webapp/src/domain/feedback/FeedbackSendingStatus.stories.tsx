import preview from "#.storybook/preview";

import { FeedbackSendingStatus } from "./FeedbackSendingStatus";

const meta = preview.meta({
	component: FeedbackSendingStatus,
	args: {
		sharedConversations: true,
		settings: { defaultFeedbackMode: "AUTOMATIC", workCopyEnabled: true },
		settingsLink: <a href="#settings" />,
	},
	argTypes: { settingsLink: { control: false } },
});

export const Default = meta.story();

export const WithoutCopyOnTheWork = meta.story({
	args: { settings: { defaultFeedbackMode: "AUTOMATIC", workCopyEnabled: false } },
});

export const Off = meta.story({
	args: { settings: { defaultFeedbackMode: "OFF", workCopyEnabled: true } },
});

export const SharedConversationsOff = meta.story({ args: { sharedConversations: false } });

export const PracticeDoesNotSendYet = meta.story({
	args: { practice: { effective: "OFF", workCopyInEffect: false }, sendingDecided: false },
});

export const PracticePostsNoCopy = meta.story({
	args: { practice: { effective: "AUTOMATIC", workCopyInEffect: false } },
});
