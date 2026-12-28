import { type LazyComponent, useLazyComponent } from "@/lib/lazy-component";

/** One tab of a page. Mount it with the tab as its `key`, because it keeps the component it starts with. */
export function TabView({ tab }: { tab: LazyComponent<object> }) {
	const View = useLazyComponent(tab);
	return <View />;
}
