import { adapter } from "./integration";

export const productFeedbackEmails = {
	updates: `When your report about Hephaestus becomes a ${adapter.name} issue, gets a public comment, changes visibility, closes or reopens.`,
	inbox: `When someone sends product feedback or a maintainer needs to act on a ${adapter.name} issue after a report is erased.`,
};
