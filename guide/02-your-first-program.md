# Your first program
<- [Previous: Install Zeron and create a project](01-install-and-create-a-project.md) | [Guide index](README.md) | [Next: The REPL](03-the-repl.md) ->

In the last chapter, you made a project. Open `src/main.zn` in the project you just made. You'll
find a `main` with nothing in it, which is a very relaxing program, but it's also hardly a program
at all. Let's give it something to do:

```zeron
fn main() {
    println("Hello, world!");
}
```

Don't worry too much about the character soup. This is what's happening there, in order:

- `fn main()` is where your program starts. The `fn` is short for "function", a named piece of
  a program. We'll make our own later; for now, `main` is the only one we need.
- The braces `{ }` hold the instructions that belong to main.
- You might have also guessed just now that `println` stands for "print line"; you'd be correct.
- The text between quotes is what will be shown. The quotes themselves are ignored by the program.
- The semicolon `;` marks the end of an instruction, like a period in a sentence. No, we can't use
  a dot for that. We already use `.` for other things. I know, I know.

## Run it

Save the file, open a terminal in your project's folder, and type `zeron run`:

```text
> zeron run
Hello, world!
```

## One buzzword after the other

A program isn't limited to having a single instruction. Most programming languages will follow
them top to bottom, Zeron included:

```zeron
fn main() {
    println("Hello, world!");
    println("I live in a computer now.")
}
```

Run it again and you'll see both lines, in that order. Swap them around and the output swaps too.

## Now break it

Delete the closing quote after world! and run it again. This time, nothing gets printed by your
program. Instead, Zeron tells you that it couldn't make sense of what you wrote.

Before running anything, Zeron reads your whole program and translates it into something the
computer can execute. This is called _compiling_, and the part of Zeron that does it is the
_compiler_. If the compiler finds a mistake, your program doesn't run at all.

You'll be seeing a lot of these messages. Everyone does, including the people who have been at this
for decades. Read the message, look at the line it points to (and the one just above it), fix one
thing, and try again. Put the quote back and you're good.

## Your turn

1. Make the program greet you by name.
1. Make it print three lines that tell a very short story.
1. Remove a parenthesis or a brace, and see what the compiler has to say about it.

> Stuck on println? If Zeron says it doesn't know what println is, your code is probably fine and the installation isn't: the project can't find Zeron's standard library, the collection of ready-made tools that println comes from. Check the steps in chapter 1.

Before we take a closer look at values and names, there's a quicker way to try Zeron: an interactive prompt.

<- [Previous: Install Zeron and create a project](01-install-and-create-a-project.md) | [Guide index](README.md) | [Next: The REPL](03-the-repl.md) ->
