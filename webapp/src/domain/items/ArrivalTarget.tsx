import {
	createContext,
	type Dispatch,
	type ReactElement,
	type ReactNode,
	type SetStateAction,
	use,
	useEffect,
	useRef,
	useState,
} from "react";
import { ConversationIcon } from "@/components/icons/concept-icons";
import { ArrivalHighlight } from "@/components/patterns/details/ArrivalHighlight";
import { Button } from "@/components/ui/button";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";

export const ItemPartLink = createContext<ItemLinks["partLink"]>(undefined);
/** Asks Hephaestus about one part of the open work. Absent where the reader cannot ask. */
export const AskAboutPart = createContext<((part: string) => void) | undefined>(undefined);
export interface Arrival {
	part: "COMMENT" | "DESCRIPTION" | "MESSAGE" | "PASSAGE";
	id: string;
}

export const ItemArrival = createContext<Arrival | undefined>(undefined);

export function ArrivalTarget({ part, id, children }: Arrival & { children: ReactElement }) {
	const target = use(ItemArrival);
	const content =
		part === "COMMENT" && id.trim() !== "" ? (
			<>
				{children}
				<AskAboutComment id={id} />
			</>
		) : (
			children
		);
	if (target?.part !== part || target.id !== id || id.trim() === "") {
		return content;
	}
	return <ArrivalMark key={id}>{content}</ArrivalMark>;
}

function AskAboutComment({ id }: { id: string }) {
	const ask = use(AskAboutPart);
	return (
		ask && (
			<Button
				variant="ghost"
				size="sm"
				className="mt-1 print:hidden"
				onClick={() => ask(`comment:${id}`)}
				data-agent-confirm="Opens your conversation with Hephaestus and marks its answers read."
			>
				<ConversationIcon data-icon="inline-start" aria-hidden />
				Ask Hephaestus
			</Button>
		)
	);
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

/** One section of a board, with the elements that a review can cite. */
interface CitedSection {
	id?: string;
	title?: string;
	elements: readonly { id: string; kind: string; text: string }[];
}

/** A part of the shown content, by what a review can cite of it. */
export type Citable =
	| { messageTs: string; text: string }
	| { section: CitedSection }
	| { passage: string; heading?: string; documentText?: string };

interface MountedPart {
	part: Citable;
	element: HTMLElement;
}

const Register = createContext<Dispatch<SetStateAction<MountedPart[]>> | null>(null);
const Mounted = createContext<{ parts: MountedPart[]; revision?: string } | null>(null);

/** Only mounted content in this item can take the place of a saved excerpt. */
export function CitableParts({ children, revision }: { children: ReactNode; revision?: string }) {
	const [parts, setParts] = useState<MountedPart[]>([]);
	return (
		<Register value={setParts}>
			<Mounted value={{ parts, revision }}>{children}</Mounted>
		</Register>
	);
}

export function CitablePart(part: Citable) {
	const register = use(Register);
	if (!register) {
		return null;
	}
	return (
		<div
			className="empty:hidden"
			ref={(element) => {
				if (!element) {
					return;
				}
				const mounted = { part, element };
				register((items) => [...items, mounted]);
				return () => register((items) => items.filter((item) => item !== mounted));
			}}
		/>
	);
}

/** The content of this item that is on the page, and the version that it shows. */
export function useCitableParts() {
	return use(Mounted);
}
