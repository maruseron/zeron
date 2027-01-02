# The REPL
<- [Previous: Your first program](02-your-first-program.md) | [Guide index](README.md) | [Next: Values, types, and variables](04-values-types-and-variables.md) ->

Sometimes you want to try a small piece of Zeron without editing a file or running the whole
project. Zeron has an interactive prompt called the REPL for this.

In a terminal, run `zeron` with no arguments (or `zeron repl`). You'll get a prompt. Type a
calculation and press Enter:

```text
> 1 + 2
$1: Int = 3
```

The answer is `3`. Zeron also prints a short label before the answer; don't worry about that
yet—it'll make sense in the next chapter.

Keep typing whenever you're curious. If Zeron finds a mistake, it prints a message like the one
from the last chapter and lets you try again. Nothing you enter at the prompt changes your
project; anything you want to keep belongs in `src/main.zn`.

You can also use this prompt throughout the guide. When you see a small code snippet, try it here
before writing it into a file. Snippets that build on earlier ones should be entered in order in
the same session, which is usually what an example expects.

When you're done, type `:quit` to leave. `:help` lists the other prompt commands.

Next, we'll look at values, types, and variables.

<- [Previous: Your first program](02-your-first-program.md) | [Guide index](README.md) | [Next: Values, types, and variables](04-values-types-and-variables.md) ->
