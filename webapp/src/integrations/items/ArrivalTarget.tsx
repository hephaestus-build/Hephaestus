import { createContext, use, useEffect, useRef, type ReactElement } from "react";
import { ArrivalHighlight } from "@/components/patterns/details/ArrivalHighlight";
import type { ItemLinks } from "@/integrations/define-integration";

export const ItemPartLink = createContext<ItemLinks["partLink"]>(undefined);
export interface Arrival {
	part: "COMMENT" | "DESCRIPTION" | "MESSAGE" | "PASSAGE";
	id: string;
}

export const ItemArrival = createContext<Arrival | undefined>(undefined);

export function ArrivalTarget({ part, id, children }: Arrival & { children: ReactElement }) {
	const target = use(ItemArrival);
	if (target?.part !== part || target.id !== id || id.trim() === "") {
		return children;
	}
	return <ArrivalMark key={id}>{children}</ArrivalMark>;
}

function ArrivalMark({ children }: { children: ReactElement }) {
	const ref = useRef<HTMLDivElement>(null);
	useEffect(() => {
		// The level sets focus when it opens. Scroll after that without stealing focus.
		const frame = requestAnimationFrame(() => ref.current?.scrollIntoView({ block: "center" }));
		return () => cancelAnimationFrame(frame);
	}, []);
	return (
		<div ref={ref} className="relative min-w-0 rounded-md">
			<ArrivalHighlight />
			{children}
		</div>
	);
}
