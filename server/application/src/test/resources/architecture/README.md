# Vertical dependencies

`VerticalBoundaries` uses ArchUnit to check compiled production classes.
It counts a forbidden pair of source and target types once per source owner.
It also checks the types in the signatures of accessed members.
A numbered class counts with its enclosing named class. Named nested classes keep their own names.
Spring Modulith separately verifies declared modules and their named interfaces.

The inventory measures what the compiler retains.
For example, Java can inline a constant in a query annotation or a timeout calculation.
The caller still needs the declaration to compile, but its class file can omit that reference.
A zero count does not prove that the source compiles independently.
Check the source imports when moving an owner.

The files under `verticals/` record known pairs.
Remove a pair when you remove its last use.
A new pair fails the check even if the total falls.
The architecture tier writes the measured counts to `build/reports/verticals/counts.tsv`.
