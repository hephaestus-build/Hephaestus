import { lazyComponent } from "@/lib/lazy-component";

/** The two tabs of Work. Each loads its code only when it opens. */
export const workTabs = {
	yours: lazyComponent(async () => {
		const module = await import("./-YourActivity");
		return module.YourActivity;
	}),
	workspace: lazyComponent(async () => {
		const module = await import("./-WorkspaceActivity");
		return module.WorkspaceActivity;
	}),
};
