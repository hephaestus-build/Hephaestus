import type { Structure, StructureMembership } from "@/integrations/people/structure";

export function membershipDetails(structure: Structure, member: StructureMembership) {
	const columns = structure.tool.people?.structures.get(structure.kind)?.columns ?? [];
	return columns.map((column) => {
		const value = column.text(member, structure);
		return (
			value !== undefined && (
				<span className="text-sm text-muted-foreground" key={column.title}>
					{column.detail?.(value) ?? value}
				</span>
			)
		);
	});
}

export function MembersNotVisible() {
	return <p className="text-sm text-muted-foreground">Members not visible</p>;
}
