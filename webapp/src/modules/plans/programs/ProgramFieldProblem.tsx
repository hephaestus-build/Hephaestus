import { FieldError } from "@/components/ui/field";

/** What is wrong with one field of the saved draft. Render it inside the `Field`. */
export function ProgramFieldProblem({ children }: { children: string | undefined }) {
	return children === undefined ? null : <FieldError match>{children}</FieldError>;
}
