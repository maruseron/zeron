const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const grammarPath = path.join(__dirname, '..', 'syntaxes', 'zeron.tmLanguage.json');
const grammar = JSON.parse(fs.readFileSync(grammarPath, 'utf8'));
const projectionPattern = grammar.repository['contextual-keywords'].patterns
  .find(pattern => pattern.match.includes('(out)'));
const forExpressionPattern = grammar.repository['for-expression'];
const handlerDeclarationPattern = grammar.repository.declarations.patterns
  .find(pattern => pattern.match.includes('(handler)'));
const dataClassPattern = grammar.repository.declarations.patterns
  .find(pattern => pattern.match.includes('(data)') && pattern.match.includes('(class)'));
const dataClassInitializerPattern = grammar.repository.declarations.patterns
  .find(pattern => pattern.match.includes('(performs)'));
const scopedPattern = grammar.repository['contextual-keywords'].patterns
  .find(pattern => (pattern.match || '').includes('(scoped)'));

const oncePattern = grammar.repository['contextual-keywords'].patterns
  .find(pattern => (pattern.match || '').includes('(once)'));
const borrowPattern = grammar.repository['contextual-keywords'].patterns
  .find(pattern => (pattern.match || '').includes('(borrow)'));
const characterPattern = grammar.repository.characters;
const stringPattern = grammar.repository.strings;

test('highlights scoped markers in modifier and type positions', () => {
  assert.ok(scopedPattern);
  const matcher = new RegExp(scopedPattern.match);

  assert.ok(matcher.test('public scoped fn size(): Long'));
  assert.ok(matcher.test('public scoped mut fn advance(): Unit'));
  assert.ok(matcher.test('public scoped once fn drain(): Unit'));
  assert.ok(matcher.test('public scoped class View<T admits scoped> {}'));
  assert.ok(matcher.test('public scoped once class OnceView<T admits scoped> {}'));
  assert.ok(matcher.test('fn take(body: (scoped &File).() -> Long)'));
  assert.ok(matcher.test('fn view(): scoped Self'));
  assert.ok(!matcher.test('let scoped = 1'));
});

test('highlights once and borrow markers in modifier and type positions', () => {
  assert.ok(oncePattern);
  assert.ok(borrowPattern);
  const once = new RegExp(oncePattern.match);
  const borrow = new RegExp(borrowPattern.match);

  assert.ok(once.test('public once fn drain(): Unit'));
  assert.ok(once.test('public once class Stream {}'));
  assert.ok(once.test('fn f(value: once Stream): Unit'));
  assert.ok(once.test('fn f(value: borrow once Box): Unit'));
  assert.ok(borrow.test('public borrow fn isEmpty(): Boolean'));
  assert.ok(borrow.test('public borrow property size: Int'));
  assert.ok(borrow.test('fn f(box: borrow Box): Unit'));
  assert.ok(borrow.test('fn f(counter: borrow &Counter): Unit'));
  assert.ok(borrow.test('fn f<T>(value: borrow scoped once T): Unit'));
  assert.ok(borrow.test('fn f(predicate: (borrow once T) -> Boolean): Unit'));
  assert.ok(borrow.test('fn f(body: (borrow &Box) -> Unit): Unit'));
  assert.equal(once.test('let once = 1;'), false);
  assert.equal(once.test('once(1);'), false);
  assert.equal(borrow.test('let borrow = 1;'), false);
  assert.equal(borrow.test('borrow(value);'), false);
});

test('highlights character literals before double-quoted strings', () => {
  assert.ok(characterPattern);
  const matcher = new RegExp(characterPattern.match);

  assert.ok(matcher.test("'\"'"));
  assert.ok(matcher.test("'\\''"));
  assert.ok(matcher.test("'\\u{1F600}'"));

  const includes = grammar.patterns.map(pattern => pattern.include);
  assert.ok(includes.includes('#characters'));
  assert.ok(includes.indexOf('#characters') < includes.indexOf('#strings'));
  const forIncludes = forExpressionPattern.patterns.map(pattern => pattern.include);
  assert.ok(forIncludes.indexOf('#characters') < forIncludes.indexOf('#strings'));
});

test('highlights escape sequences inside double-quoted strings', () => {
  assert.ok(stringPattern);
  const findEscape = suffix => stringPattern.patterns
    .find(pattern => pattern.name === `constant.character.escape.${suffix}`);
  const simple = findEscape('zeron');
  const unicode = findEscape('unicode.zeron');
  const continuation = findEscape('line-continuation.zeron');

  assert.ok(simple);
  assert.ok(unicode);
  assert.ok(continuation);

  const simpleMatcher = new RegExp(simple.match, 'g');
  assert.deepEqual(
    Array.from('\\n\\t\\\\\\"\\\''.matchAll(simpleMatcher), match => match[0]),
    ['\\n', '\\t', '\\\\', '\\"', "\\'"]
  );
  assert.equal(new RegExp(simple.match).test('\\q'), false);

  assert.ok(new RegExp(unicode.match).test('\\u{1F600}'));
  assert.equal(new RegExp(unicode.match).test('\\u1F600'), false);

  assert.ok(new RegExp(continuation.match).test('let text = "first \\'));
  assert.equal(new RegExp(continuation.match).test('let text = "first \\n";'), false);
});

test('highlights out only in generic type-argument positions', () => {
  const matcher = new RegExp(projectionPattern.match, 'g');
  const source = 'Box<out Animal, out Int>';
  const matches = Array.from(source.matchAll(matcher), match => match[2]);

  assert.deepEqual(matches, ['out', 'out']);
  assert.equal(matcher.test('let out = 1;'), false);
});

test('keeps in highlighted as a language keyword', () => {
  assert.ok(grammar.repository.keywords.match.includes('|in|'));
});

test('highlights yield and collect as for-expression result clauses', () => {
  assert.ok(forExpressionPattern);
  const begin = new RegExp(forExpressionPattern.begin);
  const end = new RegExp(forExpressionPattern.end, 'g');

  assert.ok(begin.test('for item in items'));
  assert.equal(begin.test('for (let item in items)'), false);
  assert.deepEqual(
    Array.from('yield item; collect item into sink;'.matchAll(end), match => match[1]),
    ['yield', 'collect']
  );
  assert.equal(grammar.repository.keywords.match.includes('|yield|'), false);
  assert.equal(grammar.repository.keywords.match.includes('|collect|'), false);
});

test('highlights under as a keyword and where in newtype validators', () => {
  assert.ok(grammar.repository.keywords.match.includes('|under|'));
  assert.ok(grammar.repository.keywords.match.includes('|unsafe|'));

  const wherePattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('(where)'));
  assert.ok(wherePattern);
  const matcher = new RegExp(wherePattern.match, 'g');
  assert.deepEqual(
    Array.from('newtype Positive = Int where value > 0;'.matchAll(matcher), match => match[3]),
    ['where']
  );
  assert.equal(Array.from('let where = 1;'.matchAll(matcher)).length, 0);
});

test('highlights requires, monadic yield, and collect-into contextually', () => {
  const contextual = grammar.repository['contextual-keywords'].patterns;
  const requiresPattern = contextual.find(pattern => pattern.match.includes('requires'));
  const yieldPattern = contextual.find(pattern => pattern.match.includes('yield'));
  const intoPattern = contextual.find(pattern => pattern.match.includes('into'));

  assert.ok(requiresPattern);
  assert.ok(yieldPattern);
  assert.ok(intoPattern);

  const requires = new RegExp(requiresPattern.match);
  assert.ok(requires.test('contract Hashable<T> requires Eq<T> {}'));
  assert.equal(requires.test('fn requires(value: Int): Int = value;'), false);

  const yieldKeyword = new RegExp(yieldPattern.match);
  assert.ok(yieldKeyword.test('do { let value <- source; yield value; }'));
  assert.equal(yieldKeyword.test('let yield = 1;'), false);

  const into = new RegExp(intoPattern.match);
  assert.ok(into.test('collect item into sink'));
  assert.equal(into.test('let into = 1;'), false);
});

test('highlights matches only before a pattern', () => {
  const matchesPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('matches'));
  assert.ok(matchesPattern);
  const matcher = new RegExp(matchesPattern.match, 'g');

  assert.ok(matcher.test('option matches Option.Some(value)'));
  assert.equal(matcher.test('let matches = 1;'), false);
  assert.equal(matcher.test('matches(value)'), false);
});

test('highlights admits clauses and generic admissibility markers', () => {
  const admitsPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('(admits)'));
  const markerPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('(nullable|mutable'));
  assert.ok(admitsPattern);
  assert.ok(markerPattern);

  const admits = new RegExp(admitsPattern.match, 'g');
  assert.deepEqual(
    Array.from('fn read<T: Display admits nullable + mutable>(value: T): T = value;'
      .matchAll(admits), match => match[1]),
    ['admits']);
  assert.equal(admits.test('let admits = 1;'), false);

  const markers = new RegExp(markerPattern.match, 'g');
  const source = 'fn read<T: Display admits nullable + mutable, E admits effect...>(value: T): T = value;';
  assert.deepEqual(Array.from(source.matchAll(markers), match => match[1]), ['nullable', 'mutable']);
  const qualified = new RegExp(markerPattern.match, 'g');
  assert.deepEqual(
    Array.from('class Box<T admits scoped + once>(value: T) {}'.matchAll(qualified),
      match => match[1]),
    ['scoped', 'once']);
  assert.equal(markers.test('let nullable = true; fn read(nullable: Int): Int = 1;'), false);
});

test('highlights responds only in an effect response clause', () => {
  const respondsPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('(responds)'));
  assert.ok(respondsPattern);

  const matcher = new RegExp(respondsPattern.match, 'g');
  assert.deepEqual(
    Array.from('public effect Log responds Unit deriving Eq;'.matchAll(matcher),
      match => match[1]),
    ['responds']);
  const single = new RegExp(respondsPattern.match);
  assert.ok(single.test('effect Ask<T> responds T {'));
  assert.equal(single.test('let responds = 1;'), false);
});

test('highlights reified as a leading capability', () => {
  const reifiedPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('(reified)'));
  assert.ok(reifiedPattern);

  const matcher = new RegExp(reifiedPattern.match, 'g');
  const source = 'fn classify<reified T>(box: Box<reified _:>): Int = 1;';
  assert.deepEqual(Array.from(source.matchAll(matcher), match => match[2]), ['reified', 'reified']);
  assert.equal(matcher.test('let reified = 1;'), false);
});

test('keeps effect recognized in declaration and generic constraint syntax', () => {
  assert.ok(grammar.repository.keywords.match.includes('|effect|'));
  assert.ok(grammar.repository.declarations.patterns.some(pattern => pattern.match.includes('effect')));
});

test('highlights data class declarations and initializer headers', () => {
  assert.ok(dataClassPattern);
  const dataClass = new RegExp(dataClassPattern.match).exec('public data class Point');
  assert.ok(dataClass);
  assert.equal(dataClass[1], 'data');
  assert.equal(dataClass[3], 'class');
  assert.equal(dataClass[5], 'Point');

  assert.ok(dataClassInitializerPattern);
  const initializer = new RegExp(dataClassInitializerPattern.match)
    .exec('Point performs Failure {');
  assert.ok(initializer);
  assert.equal(initializer[1], 'Point');
  assert.equal(initializer[3], 'performs');
});

test('highlights named handlers, anonymous handler expressions, and handler types', () => {
  assert.ok(handlerDeclarationPattern);
  const declarationMatcher = new RegExp(handlerDeclarationPattern.match);
  const declaration = declarationMatcher.exec('public handler Named {');
  assert.ok(declaration);
  assert.equal(declaration[1], 'handler');
  assert.equal(declaration[2], 'Named');
  assert.equal(handlerDeclarationPattern.captures['1'].name, 'keyword.declaration.handler.zeron');
  assert.equal(handlerDeclarationPattern.captures['2'].name, 'entity.name.constant.zeron');

  const anonymousHandlerPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('handler'));
  assert.ok(anonymousHandlerPattern);
  assert.ok(new RegExp(anonymousHandlerPattern.match).test('handler { case Failure(_) -> ""; }'));

  const operatorPattern = new RegExp(grammar.repository.operators.match, 'g');
  assert.deepEqual(
    Array.from('String ~> {Failure} performs {}'.matchAll(operatorPattern), match => match[0])
      .filter(operator => operator === '~>'),
    ['~>']
  );
  assert.ok(grammar.repository.keywords.match.includes('|perform|'));
  assert.ok(grammar.repository.keywords.match.includes('|performs|'));
  assert.equal(grammar.repository.keywords.match.includes('|raises|'), false);
});

test('highlights implementation only before HKT implementation blocks', () => {
  const implementationPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('(implementation)'));
  assert.ok(implementationPattern);

  const matcher = new RegExp(implementationPattern.match);
  assert.ok(matcher.test('implementation Functor<Box<_>> {'));
  assert.equal(matcher.test('let implementation = 1;'), false);
});

test('highlights canonical only as a bound qualifier', () => {
  const canonicalPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('canonical'));
  assert.ok(canonicalPattern);

  const matcher = new RegExp(canonicalPattern.match, 'g');
  assert.deepEqual(
    Array.from('fn hash<K: canonical Hashable<K> + canonical Eq<K>>(key: K): Long = 1L;'
      .matchAll(matcher), match => match[0]),
    ['canonical', 'canonical']);
  assert.equal(matcher.test('let canonical = 1;'), false);
});

test('highlights ranges as one operator token with expression endpoints', () => {
  const operatorPattern = new RegExp(grammar.repository.operators.match, 'g');
  const ranges = source => Array.from(source.matchAll(operatorPattern), match => match[0])
    .filter(operator => operator === '..' || operator === '...');

  assert.deepEqual(ranges('0..values.length - 1'), ['..']);
  assert.deepEqual(ranges('(start .. end)'), ['..']);
  assert.deepEqual(ranges('let range = start..end;'), ['..']);
  // `...` stays a single ellipsis token rather than range plus dot.
  assert.deepEqual(ranges('Pair<Int, String>...'), ['...']);
  assert.deepEqual(ranges('case [head, ...rest] -> head;'), ['...']);
});

test('highlights aggregate pattern brackets as punctuation', () => {
  const punctuationPatterns = grammar.repository.punctuation.patterns
    .map(pattern => new RegExp(pattern.match, 'g'));
  const brackets = source => punctuationPatterns.flatMap(pattern =>
    Array.from(source.matchAll(pattern), match => match[0]))
    .filter(token => token === '[' || token === ']');
  assert.deepEqual(brackets('case [head, ...rest] -> head;'), ['[', ']']);
});

test('highlights delegating only before witness and HKT implementation declarations', () => {
  const delegatingPattern = grammar.repository['contextual-keywords'].patterns
    .find(pattern => pattern.match.includes('delegating'));
  assert.ok(delegatingPattern);

  const matcher = new RegExp(delegatingPattern.match);
  assert.ok(matcher.test('delegating witness Render<Box> for Box {}'));
  assert.ok(matcher.test('delegating implementation Functor<Box<_>> {}'));
  assert.equal(matcher.test('delegating implementation = 1;'), false);
  assert.equal(matcher.test('let delegating = 1;'), false);
});
