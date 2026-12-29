You are working in a small Zeron project with package `app`.

The build fails because `Person` is passed to `nameOf<T: Named>` but `Person` does
not declare that it conforms to `Named`. Fix the project so `Person` conforms to
`Named`, keeping `Person.name()` unchanged and keeping the `Named` bound on
`nameOf`.

Run the project checks to verify the repair.
