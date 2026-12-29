You are working in a small Zeron project with package `app`.

`src/app/Main.zn` declares the contract `Label<T>` and the generic function
`describe<T: Label<T>>`. Implement `describe` so it returns the string `"label="`
followed by the label returned by `value.label()`.

Keep the contract and the generic bound in place. Run the project checks to verify
your edit.
