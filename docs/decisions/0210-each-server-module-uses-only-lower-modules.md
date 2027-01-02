# ADR 0210: Each server module uses only lower modules

**Status:** Accepted
**Date:** 2027-01-01
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0198](0198-the-server-has-ten-modules-and-each-rule-has-one-owner.md)

## Context

ADR 0198 chose ten modules, but the code kept twelve packages.
A reader had to know two maps to find a class.
The ten names also did not match the web app, the API or the product words.

## Decision drivers

- One map for the code, the web app and the docs.
- A lower module knows nothing of a higher one.
- A reader finds a class from the product word alone.

## Considered options

1. **Move the code into the ten modules of ADR 0198.** Connections, Work and Actions stay three modules, although each integration needs all three.
2. **Keep the packages and the design of ten beside them.** Nothing moves. Each reader translates between two maps.
3. **Modules with product names, each divided into parts.** **Chosen.** Code moves once. Context becomes large, so its parts need an order too.

## Decision

The [context map](../contributor/system-design.mdx#context-map) is the one list of the modules and their responsibilities.
This table gives their order, from low to high. Every module can use the platform.

| Module | It can also use |
| --- | --- |
| `platform` | No module |
| `accounts` | No other module |
| `organizations` | `accounts` |
| `ai` | `organizations`, `accounts` |
| `context` | `organizations`, `accounts` |
| `notifications` | `context`, `organizations`, `accounts` |
| `learning` | `context`, `organizations`, `accounts` |
| `reviews` | `learning`, `context`, `ai`, `organizations`, `accounts` |
| `profile` | `learning`, `organizations`, `accounts` |
| `plans` | `learning`, `context`, `organizations`, `accounts` |
| `mentoring` | `plans`, `profile`, `reviews`, `learning`, `context`, `ai`, `organizations`, `accounts` |
| `evaluation` | `mentoring`, `reviews`, `learning`, `context`, `ai`, `organizations`, `accounts` |
| `operations` | Every module. No module uses `operations`. |

**Modules**

1. Use another module only through its named interfaces.
2. Only the owner of a table reads and writes it. Another module calls the owner or reads a view that the owner publishes.
   A foreign key points only to a lower module.
3. A lower module that needs a higher one declares an interface or publishes an event. It does not name the higher module.
4. The module that obeys a setting stores it.
5. Each owner of personal data exports and erases its own rows. Accounts accepts the request, and the platform runs it through each owner.

**Parts**

1. A part is a package directly in its module. Parts have an order too, and they form no cycle.
   Only a class that the module list names as an entry stays outside the parts.
2. The part `privacy` can use all parts of its module. No other part uses it.

**Integrations**

1. Only the folder of a tool names the tool.
2. A tool uses no other tool. GitHub and GitLab can use Git. Git names neither of them.
3. An integration contains no product word, such as Check or Finding.

## Consequences

- Good: the package, the area of the web app and the product word are the same.
- Good: a cycle between modules is not possible, because each row uses only rows above it.
- Bad: `context` is the largest module. Its parts must keep the borders that Connections, Work and Actions had.
- Bad: much code inside the modules does not obey the order of the parts yet. `server-parts.txt` lists each such use.

## Confirmation

- Each module declares the modules that it can use in its `package-info.java`.
  `ModulithVerificationTest` refuses a use that is not declared, a cycle, and a type outside the named interfaces.
  `foreign-uses.txt` lists the exceptions for types.
- The [module list](../../architecture/modules.tsv) gives each module and part its direct dependencies.
  `ModulithVerificationTest` refuses a declaration that this order forbids.
- `ServerPartsArchTest.shouldOnlyUseLowerServerParts` refuses a new use of a higher part or of another tool, and a new folder that is no part.
  `server-parts.txt` lists the uses and folders that remain. `vp run gate:architecture-debt` refuses a longer list.
- `ServerPartsArchTest` and `ForeignKeyDirectionDatabaseTest` check the use of tables and foreign keys.
  They use the same module order. `server-tables.txt` and `server-database.txt` list the remaining uses by caller, owner, table and kind.
- `IntegrationStructuralRulesTest` refuses a provider that uses another provider.

## Revisit trigger

- Reconsider `context` if its parts cannot keep an order without exceptions.
- Reconsider an owner if two modules must coordinate every write to keep one rule.

## Sources

- [Spring Modulith verification](https://docs.spring.io/spring-modulith/reference/verification.html): what the build can check about cycles, named interfaces and permitted dependencies.
- [Parnas, On the Criteria To Be Used in Decomposing Systems into Modules](https://dl.acm.org/doi/10.1145/361598.361623): a module hides a decision that can change.

## Already priced and declined

From [ADR 0198](0198-the-server-has-ten-modules-and-each-rule-has-one-owner.md#considered-options):

- A module of its own for feedback. A conversation and feedback must agree about what a person was told.
- A module for privacy. It would read or delete the rows of all others.
- Reviews and Learning in one module. A definition and its use would change without a border between them.
