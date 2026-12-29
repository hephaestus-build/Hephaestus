import { useEffect } from "react";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import {
	type DetailStackControls,
	type DetailStackOptions,
	useDetailStack,
} from "@/components/patterns/details/drawer/use-detail-stack";
import { renderWithRouter } from "@/test/router-harness";

function Probe({
	options,
	onControls,
}: {
	options?: DetailStackOptions;
	onControls: (controls: DetailStackControls) => void;
}) {
	const controls = useDetailStack(options);
	useEffect(() => onControls(controls));
	return null;
}

export async function renderDetailStack(options?: DetailStackOptions) {
	let latest: DetailStackControls | undefined;
	const { router } = await renderWithRouter(
		<Probe
			options={options}
			onControls={(controls) => {
				latest = controls;
			}}
		/>,
		"/",
	);
	const controls = (): DetailStackControls => {
		if (latest === undefined) {
			throw new Error("The probe has rendered");
		}
		return latest;
	};
	const stack = () => {
		const search: unknown = router.state.location.search;
		return stackInSearch(
			typeof search === "object" && search !== null && "detail" in search
				? search.detail
				: undefined,
		);
	};
	const index = () => router.history.location.state.__TSR_index;
	return { router, controls, stack, index };
}
