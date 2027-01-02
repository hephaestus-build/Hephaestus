---
name: Three values, two owners
summary: A recipe app with a search, favorites and a number on a tab. Find the view that should own each value.
---

An app shows recipes in two tabs.
The first tab lists all recipes and has a search field.
The second lists the favorites, and its tab shows how many there are.

These views exist:

```text
RecipeApp
├── RecipeList      with the search field
│   └── RecipeRow   with a heart to add a favorite
└── FavoriteList
```

Three values change while the app is open: the search text, the favorites, and the number on the tab.

## Before you read on

For each value, write down who reads it and who changes it.
Then choose its owner.

## One way to decide

| Value | Who needs it | Owner |
| --- | --- | --- |
| Search text | Only `RecipeList` | `RecipeList` |
| Favorites | `RecipeRow` changes them, `FavoriteList` and the tab read them | `RecipeApp` |
| Number on the tab | The tab | Nobody, because it can be counted |

This excerpt shows only where the values live.
`RecipeRow`, `FavoriteList` and the two models aren’t shown.

```swift
struct RecipeApp: View {
    @State private var favorites = Favorites()
    let recipes: [Recipe]

    var body: some View {
        TabView {
            Tab("Recipes", systemImage: "book") {
                RecipeList(recipes: recipes, favorites: favorites)
            }
            Tab("Favorites", systemImage: "heart") {
                FavoriteList(recipes: recipes, favorites: favorites)
            }
            .badge(favorites.ids.count)
        }
    }
}

struct RecipeList: View {
    let recipes: [Recipe]
    let favorites: Favorites
    @State private var search = ""

    var body: some View {
        NavigationStack {
            List(recipes.filter { search.isEmpty || $0.name.contains(search) }) { recipe in
                RecipeRow(recipe: recipe, favorites: favorites)
            }
            .searchable(text: $search)
        }
    }
}
```

`Favorites` is an `@Observable` class with the set of chosen recipe numbers in `ids`.
It sits in the lowest view that contains everyone who needs it.

## Your turn

- The favorites should also get a search. Does the search text move up to `RecipeApp`?
- What would go wrong if the number on the tab were stored in its own `@State`?
