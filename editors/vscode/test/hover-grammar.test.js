const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const extensionRoot = path.join(__dirname, '..');
const packageJson = JSON.parse(fs.readFileSync(path.join(extensionRoot, 'package.json'), 'utf8'));
const grammar = JSON.parse(fs.readFileSync(
  path.join(extensionRoot, 'syntaxes', 'zeron.tmLanguage.json'), 'utf8'));
const hoverGrammar = JSON.parse(fs.readFileSync(
  path.join(extensionRoot, 'syntaxes', 'zeron-hover.tmLanguage.json'), 'utf8'));

test('registers a hover-only language without file extensions', () => {
  const hoverLanguage = packageJson.contributes.languages
    .find(language => language.id === 'zeron-hover');
  assert.ok(hoverLanguage);
  assert.equal(hoverLanguage.extensions, undefined);

  const hoverContribution = packageJson.contributes.grammars
    .find(contribution => contribution.language === 'zeron-hover');
  assert.ok(hoverContribution);
  assert.equal(hoverContribution.scopeName, hoverGrammar.scopeName);
  assert.equal(hoverContribution.path, './syntaxes/zeron-hover.tmLanguage.json');

  const zeronContribution = packageJson.contributes.grammars
    .find(contribution => contribution.language === 'zeron');
  assert.equal(zeronContribution.scopeName, 'source.zeron');
});

test('includes the regular Zeron grammar in the hover grammar', () => {
  assert.equal(hoverGrammar.scopeName, 'source.zeron.hover');
  assert.ok(hoverGrammar.patterns.some(pattern => pattern.include === 'source.zeron'));
});

test('scopes hover-only labels such as intrinsic and value', () => {
  const hoverLabelPattern = hoverGrammar.repository['hover-labels'].patterns
    .find(pattern => pattern.name === 'keyword.other.hover-label.zeron');
  assert.ok(hoverLabelPattern);

  const matcher = new RegExp(hoverLabelPattern.match);
  for (const line of [
    'intrinsic type Int',
    'value size: Int',
    'type: Option<Int>',
    'constructor new(value: Int)',
    'external fn println(message: String)',
    'model UserWire: SqlModel<User>',
    'witness method compareTo(other: Int) -> Int',
    'function value Int -> Int',
    'extension on Int via Integral<Int>',
    'anonymous Eq + Hashable'
  ]) {
    assert.ok(matcher.test(line), `Expected a hover label in: ${line}`);
  }

  assert.equal(matcher.test('fn intrinsic(value: Int): Int = value;'), false);
  assert.equal(matcher.test('let value = 1;'), false);
});

test('keeps hover labels out of regular .zn highlighting', () => {
  assert.equal(grammar.scopeName, 'source.zeron');
  assert.equal(grammar.repository['hover-labels'], undefined);
  assert.ok(!grammar.patterns.some(pattern => pattern.include === '#hover-labels'));

  const builtinTypes = grammar.repository.types.patterns
    .find(pattern => pattern.name === 'support.type.builtin.zeron');
  assert.ok(builtinTypes);
  assert.ok(new RegExp(builtinTypes.match).test('value size: Int'));
});
