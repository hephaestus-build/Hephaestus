import { cn } from "cn";

type PartClassName<State> = string | ((state: State) => string | undefined);

const partClass = <State>(base: string, className: PartClassName<State> | undefined) =>
	typeof className === "function"
		? (state: State) => cn(base, className(state))
		: cn(base, className);

export { partClass, type PartClassName };
