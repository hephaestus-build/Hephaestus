import { lazyComponent } from "@/lib/lazy-component";

/** The two tabs of Practices. Each loads its code only when it opens. */
export const practicesTabs = {
	yours: lazyComponent(async () => {
		const module = await import("./-YourPractices");
		return module.YourPractices;
	}),
	workspace: lazyComponent(async () => {
		const module = await import("./-WorkspacePractices");
		return module.WorkspacePractices;
	}),
};
