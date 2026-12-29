import { cn } from "cn";
import { Fork } from "@/integrations/figma/components/Fork";
import type { Surface } from "@/integrations/figma/examples/Design";
import { Shape, type DiagramNode } from "./FigJam";
import f from "./DecisionFlow.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

interface Exit {
	when: string;
	target: DiagramNode;
}
export function DecisionFlow({
	start,
	decision,
	exits,
	register = "native",
}: Surface & { start: DiagramNode; decision: string; exits: readonly [Exit, Exit] }) {
	return (
		<div dir="ltr" className={cn(s.root, f.flow)} data-register={register}>
			<Shape node={start} register={register} />
			<span className={f.arrow} aria-hidden />
			<Shape node={{ shape: "diamond", label: decision, color: "yellow" }} />
			<Fork decorative labels={[exits[0].when, exits[1].when]} />
			<div className={f.exits}>
				{exits.map(({ target, when }) => (
					<div key={when}>
						<span className="sr-only">{when}</span>
						<Shape node={target} register={register} />
					</div>
				))}
			</div>
		</div>
	);
}
