You are working in a small Zeron project with package `app`.

Find the standard-library assertion for equality. In `answer.json`, write a JSON
object with these fields:

- `declaration`: the fully qualified declaration name of the assertion.
- `effect`: the name of the effect that the assertion performs.

Then implement `public fn checkEqual(value: Int): Unit performs TestFailure` in
`src/app/Main.zn` so that it uses that assertion to check that `value` equals `4`.
Keep `main` compiling.
