#!/usr/bin/env python3
"""Find what the unused-code inspection doesn't see: bundle keys, resource files and plugin.xml registrations.

dead_code.py finds unused Kotlin/Java declarations with IntelliJ's inspections. This script reads all modules
(hs-edu-format, hs-framework-storage, intellij-plugin/**, every branches/<version>) as text and reports:

  bundle-key        keys of resources/**/*.properties bundles that nothing references: code literals, XML
                    attributes, or the platform's conventions (action.<id>.text, group.<id>.description,
                    toolwindow.stripe.<id>, ...); translations in hs-localization of keys the base bundle lacks
  resource          icons, templates, styles and other resource files that nothing references by path or name.
                    _dark/@2x/@WxH variants go with their icon, new-UI icons through *IconMappings.json, an icon
                    loaded only into an *Icons.java field that nothing uses counts as unused
  action            actions and groups in plugin.xml that no menu, toolbar, shortcut or code reaches (still in
                    Find Action unless internal, so "not-in-menu", not dead), and action ids code looks up that
                    nothing registers
  extension-point   extension points that no XML implements or whose name no code reads; EP names read in code
                    but never declared
  registry          registry keys and experimental features that no code reads, or that code reads but nothing
                    declares
  registration      notification groups, services that nothing requests, listeners of topics nobody publishes,
                    PropertiesComponent keys written but never read (or read but never written), theme keys

A reference only from test sources (testSrc, testUi, testResources, testData) makes a finding "tests-only".
A string held in an ALL_CAPS constant counts where the constant is used: a key in an unused constant is unused.
Names that code may build (string templates, concatenation, String.format, a literal that is a prefix) are
listed as "maybe-dynamic" with the literal that may build them, for review rather than removal.

Writes unused-resources.md and unused-resources.csv to --out. Standard library only, takes a few seconds.

Usage:
  python3 scripts/dead-code/unused_resources.py
  python3 scripts/dead-code/unused_resources.py --root . --out build/reports/dead-code
"""
import argparse
import bisect
import collections
import csv
import json
import os
import re
import sys
import xml.parsers.expat
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
SCAN_DIRS = ("hs-edu-format", "hs-framework-storage", "intellij-plugin", "buildSrc")
SKIP_DIRS = {"build", "out", ".gradle", ".git", ".idea", ".intellijPlatform", ".kotlin", "node_modules", ".claude",
             ".codegraph"}
TEST_DIRS = {"testSrc", "testUi", "testResources", "testData"}
CODE_EXT = {".kt", ".kts", ".java"}
TEXT_EXT = {".html", ".htm", ".css", ".js", ".json", ".ft", ".properties", ".txt", ".py", ".yaml", ".yml", ".gradle",
            ".toml", ".xml"}
LOCALIZATION = "/resources/localization/"
OUR_NS = "HyperskillEducational"
OUR_KEY_PREFIXES = ("hyperskill.", "edu.", "HyperskillEducational.", "Hyperskill.")

CATEGORIES = ("bundle-key", "resource", "action", "extension-point", "registry", "registration")
CATEGORY_TITLES = {
    "bundle-key": "Message bundle keys",
    "resource": "Resource files",
    "action": "Actions and groups",
    "extension-point": "Extension points",
    "registry": "Registry keys and experimental features",
    "registration": "Other registrations and settings keys",
}
STATUS_TEXT = {  # in report order: the surest removals first
    "unused": "nothing references it",
    "never-read": "declared, but no code reads it",
    "never-requested": "a service that no code requests",
    "never-published": "a listener of a topic that no code publishes",
    "no-implementation": "declared, but no XML implements it",
    "unregistered": "looked up in code, but nothing registers it",
    "undeclared": "read in code, but nothing declares it",
    "stale-mapping": "an icon mapping entry points to a file that doesn't exist",
    "tests-only": "only tests reference it",
    "not-in-menu": "registered, in no menu or toolbar, no shortcut, no code looks it up: Find Action only",
    "never-shown": "a group that no menu, toolbar or code shows",
    "written-never-read": "written, but no code reads it",
    "read-never-written": "read, but no code writes it",
    "orphan-translation": "translated, but the base bundle or resource no longer has it",
    "maybe-dynamic": "no literal reference, but code may build the name",
}
STATUS_ORDER = {status: i for i, status in enumerate(STATUS_TEXT)}


# ---------------------------------------------------------------------------------------------------------------
# Sources


def module_of(rel):
    parts = rel.split("/")
    if len(parts) == 1:
        return "root"
    if parts[0] != "intellij-plugin":
        return parts[0]
    if parts[1] in ("src", "resources", "testSrc", "testUi", "testResources", "build.gradle.kts"):
        return "intellij-plugin"
    nested = ("src", "resources", "testSrc", "testResources", "testData", "branches", "build.gradle.kts")
    if parts[1] in ("hs-features", "hs-Cpp", "hs-sql") and len(parts) > 3 and parts[2] not in nested:
        return "/".join(parts[1:3])
    return parts[1]


class Source:
    def __init__(self, rel, path):
        self.rel = rel
        self.path = path
        self.ext = os.path.splitext(rel)[1].lower()
        self.test = any(part in TEST_DIRS for part in rel.split("/"))
        self.module = module_of(rel)
        self.raw = ""
        self.code = ""        # code files: comments and string contents blanked, offsets kept
        self.nocomment = ""   # code files: comments blanked
        self.lits = []
        self.xml = None       # parsed XML root
        self.package = ""
        self._newlines = None
        self._classes = None

    def line_of(self, offset):
        if self._newlines is None:
            self._newlines = [m.start() for m in re.finditer("\n", self.raw)]
        return bisect.bisect_left(self._newlines, offset) + 1

    def __repr__(self):
        return self.rel


class Lit:
    """A string literal of code, or an attribute value / text of an XML file."""
    __slots__ = ("src", "start", "end", "parts", "exprs", "line", "decl", "decl_offset", "decl_kind", "prev", "next")

    def __init__(self, src, start, end, parts, line):
        self.src, self.start, self.end, self.parts, self.line = src, start, end, parts, line
        self.exprs = []  # the template expressions between the parts
        self.decl = self.decl_offset = self.decl_kind = None
        self.prev = self.next = ""

    @property
    def value(self):
        return self.parts[0] if len(self.parts) == 1 else None

    def where(self):
        return f"{self.src.rel}:{self.line}"


@dataclass
class Node:
    tag: str
    attrs: dict
    line: int
    parent: object
    children: list
    text: str = ""

    def walk(self):
        yield self
        for child in self.children:
            yield from child.walk()


def parse_xml(raw):
    parser = xml.parsers.expat.ParserCreate()
    stack, holder = [], []

    def start(tag, attrs):
        node = Node(tag, attrs, parser.CurrentLineNumber, stack[-1] if stack else None, [])
        if stack:
            stack[-1].children.append(node)
        else:
            holder.append(node)
        stack.append(node)

    def end(_tag):
        stack.pop()

    def chars(data):
        if stack:
            stack[-1].text += data

    parser.StartElementHandler, parser.EndElementHandler, parser.CharacterDataHandler = start, end, chars
    try:
        parser.Parse(raw, True)
    except xml.parsers.expat.ExpatError:
        return None
    return holder[0] if holder else None


CODE_SPECIAL = re.compile(r"[/\"'{}]")
COMMENT_TOKENS = re.compile(r"\*/|/\*")
CHAR_LIT = re.compile(r"'(?:\\u[0-9a-fA-F]{4}|\\.|[^'\\\n])'")
IDENT = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
ESCAPES = {"n": "\n", "t": "\t", "r": "\r", "b": "\b", "0": "\0"}


def lex(text, kotlin):
    """Kotlin/Java: string literals (static parts around templates) and the text with comments/strings blanked."""
    n = len(text)
    comment_ranges, string_ranges, lits = [], [], []
    str_special = re.compile(r"[\"\\$\n]" if kotlin else r"[\"\\\n]")
    raw_special = re.compile(r"[\"$]" if kotlin else r"[\"\\]")

    def scan_code(i, in_template):
        depth = 0
        while True:
            m = CODE_SPECIAL.search(text, i)
            if not m:
                return n
            i = m.start()
            c = text[i]
            if c == "/":
                following = text[i + 1:i + 2]
                if following == "/":
                    j = text.find("\n", i)
                    j = n if j < 0 else j
                    comment_ranges.append((i, j))
                    i = j
                elif following == "*":
                    j, level = i + 2, 1
                    while level:
                        t = COMMENT_TOKENS.search(text, j)
                        if not t:
                            j = n
                            break
                        j = t.end()
                        if t.group() == "*/":
                            level -= 1
                        elif kotlin:
                            level += 1
                    comment_ranges.append((i, j))
                    i = j
                else:
                    i += 1
            elif c == '"':
                i = scan_string(i)
            elif c == "'":
                cm = CHAR_LIT.match(text, i)
                if cm:
                    string_ranges.append((i + 1, cm.end() - 1))
                    i = cm.end()
                else:
                    i += 1
            elif c == "{":
                depth += 1
                i += 1
            else:
                if in_template and depth == 0:
                    return i
                depth -= 1
                i += 1

    def scan_string(start):
        raw = text.startswith('"""', start)
        i = start + (3 if raw else 1)
        special = raw_special if raw else str_special
        parts, exprs, cur, seg_start = [], [], [], i
        content_end = n
        while True:
            m = special.search(text, i)
            if not m:
                cur.append(text[i:])
                i = content_end = n
                break
            j = m.start()
            cur.append(text[i:j])
            c = text[j]
            if c == '"':
                if not raw:
                    i, content_end = j + 1, j
                    break
                if text.startswith('"""', j):
                    k = j
                    while text.startswith('"', k + 3):
                        k += 1
                    cur.append('"' * (k - j))
                    i, content_end = k + 3, k
                    break
                cur.append('"')
                i = j + 1
            elif c == "\n":
                i = content_end = j
                break
            elif c == "\\":
                following = text[j + 1:j + 2]
                cur.append(ESCAPES.get(following, following))
                i = j + 2
            else:  # "$" in Kotlin
                if text.startswith("${", j):
                    parts.append("".join(cur))
                    cur = []
                    string_ranges.append((seg_start, j))
                    close = scan_code(j + 2, True)
                    exprs.append(text[j + 2:close].strip())
                    i = seg_start = close + 1
                    continue
                im = IDENT.match(text, j + 1)
                if im:
                    parts.append("".join(cur))
                    exprs.append(im.group())
                    cur = []
                    string_ranges.append((seg_start, j))
                    i = seg_start = im.end()
                    continue
                cur.append("$")
                i = j + 1
        parts.append("".join(cur))
        string_ranges.append((seg_start, content_end))
        lits.append((start, i, parts, exprs))
        return i

    scan_code(0, False)

    def blanked(ranges):
        out, prev = [], 0
        for a, b in sorted(ranges):
            if a < prev:
                continue
            out.append(text[prev:a])
            out.append(re.sub(r"[^\n]", " ", text[a:b]))
            prev = b
        out.append(text[prev:])
        return "".join(out)

    nocomment = blanked(comment_ranges)
    code = blanked(comment_ranges + string_ranges)
    return code, nocomment, lits


DECL_BEFORE = re.compile(r"(?:\bconst\s+val|\bval|\bvar|\bString)\s+([A-Z][A-Z0-9_]*)\s*(?::\s*[@\w.?<> ]+?)?\s*=\s*$")
ICON_FIELD_BEFORE = re.compile(
    r"\bIcon\s+([A-Za-z_]\w*)\s*=\s*(?:load|IconLoader\s*\.\s*getIcon|IconManager\s*\.\s*getInstance\(\)\s*\.\s*getIcon)"
    r"\s*\(\s*$")
CLASS_DECL = re.compile(r"\b(?:class|object|interface)\s+([A-Za-z_]\w*)")


def prev_char(code, i):
    j = i - 1
    while j >= 0 and code[j] in " \t\r\n":
        j -= 1
    return code[j] if j >= 0 else ""


def next_char(code, i):
    j, n = i, len(code)
    while j < n and code[j] in " \t\r\n":
        j += 1
    return code[j] if j < n else ""


def header_body_start(code, i):
    """The offset of the `{` that opens the body of a class whose header ends at i, None if it has no body."""
    depth, n = 0, len(code)
    while i < n:
        c = code[i]
        if c in "([":
            depth += 1
        elif c in ")]":
            depth -= 1
        elif depth <= 0:
            if c == "{":
                return i
            if c in ";=":
                return None
            if c == "\n":
                before = prev_char(code, i)
                after = next_char(code, i)
                rest = code[i:i + 200].lstrip()
                if before not in ",:(" and after not in ":,{" and not rest.startswith(("where", "extends", "implements")):
                    return None
        i += 1
    return None


def class_ranges(src):
    if src._classes is None:
        stack, match = [], {}
        for m in re.finditer(r"[{}]", src.code):
            if m.group() == "{":
                stack.append(m.start())
            elif stack:
                match[stack.pop()] = m.start()
        ranges = []
        for m in CLASS_DECL.finditer(src.code):
            body = header_body_start(src.code, m.end())
            if body is not None and body in match and m.group(1) != "Companion":
                ranges.append((m.group(1), body, match[body]))
        src._classes = ranges
    return src._classes


def owner_of(src, offset):
    best = None
    for name, body, end in class_ranges(src):
        if body < offset < end and (best is None or body > best[1]):
            best = (name, body)
    return best[0] if best else None


def simple_name(fqn):
    return re.split(r"[.$]", fqn)[-1]


def imports_member(src, owner, name):
    """Whether src imports owner.name, or all members of owner (owner.* or owner.Companion.*)."""
    member = r"[\w.]*\.%s" % name if owner is None else r"[\w.]*\b%s(?:\.Companion)?\.(?:%s|\*)" % (owner, name)
    return re.search(r"^\s*import\s+(?:static\s+)?%s\s*;?\s*$" % member, src.code, re.M) is not None


# ---------------------------------------------------------------------------------------------------------------
# The repository index


class Repo:
    def __init__(self, root):
        self.root = Path(root)
        self.sources = []
        for top in SCAN_DIRS:
            for dirpath, dirnames, filenames in os.walk(self.root / top):
                dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
                for filename in sorted(filenames):
                    path = Path(dirpath) / filename
                    self.sources.append(Source(path.relative_to(self.root).as_posix(), path))
        for path in sorted(self.root.glob("*.gradle.kts")):
            self.sources.append(Source(path.name, path))
        for src in self.sources:
            if src.ext in CODE_EXT or src.ext in TEXT_EXT:
                try:
                    src.raw = src.path.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    pass
        self.code = [s for s in self.sources if s.ext in CODE_EXT]
        self.xmls = [s for s in self.sources if s.ext == ".xml"]
        self.texts = [s for s in self.sources if s.ext in TEXT_EXT and s.ext != ".xml"]
        self.exact = collections.defaultdict(list)        # literal value -> [Lit]
        self.const_decls = collections.defaultdict(list)  # ALL_CAPS name -> [Lit] it is initialized with
        self.decl_count = collections.Counter()           # ALL_CAPS name -> how many declarations, any initializer
        self.token_files = collections.defaultdict(set)   # identifier -> sources whose code uses it
        self.class_files = collections.defaultdict(set)   # simple class name -> sources declaring it
        self._uses = {}
        self._lex_code()
        self._index_xml()
        self.descriptors = [s for s in self.xmls if s.xml is not None and s.xml.tag == "idea-plugin"]
        self.dynamic = Dynamic(self)

    def _lex_code(self):
        decl_any = re.compile(r"\b(?:val|var)\s+([A-Z][A-Z0-9_]*)\s*[:=]|\b(?:final|static)\s+[\w<>\[\], ]+?\s+"
                              r"([A-Z][A-Z0-9_]*)\s*=")
        for src in self.code:
            src.code, src.nocomment, raw_lits = lex(src.raw, src.ext in (".kt", ".kts"))
            pm = re.search(r"^\s*package\s+([\w.]+)", src.code, re.M)
            src.package = pm.group(1) if pm else ""
            for token in set(IDENT.findall(src.code)):
                self.token_files[token].add(src)
            for m in CLASS_DECL.finditer(src.code):
                self.class_files[m.group(1)].add(src)
            for m in decl_any.finditer(src.code):
                self.decl_count[m.group(1) or m.group(2)] += 1
            for start, end, parts, exprs in raw_lits:
                lit = Lit(src, start, end, parts, src.line_of(start))
                lit.exprs = exprs
                lit.prev, lit.next = prev_char(src.code, start), next_char(src.code, end)
                window_start = max(0, start - 200)
                before = src.code[window_start:start]
                dm = DECL_BEFORE.search(before)
                im = ICON_FIELD_BEFORE.search(before)
                if dm:
                    lit.decl, lit.decl_offset, lit.decl_kind = dm.group(1), window_start + dm.start(1), "const"
                    self.const_decls[lit.decl].append(lit)
                elif im and lit.next == ")":
                    lit.decl, lit.decl_offset, lit.decl_kind = im.group(1), window_start + im.start(1), "icon"
                src.lits.append(lit)
                if lit.value is not None:
                    self.exact[lit.value].append(lit)

    def _index_xml(self):
        for src in self.xmls:
            src.xml = parse_xml(src.raw)
            if src.xml is None:
                continue
            for node in src.xml.walk():
                values = list(node.attrs.values())
                if node.text.strip():
                    values.append(node.text.strip())
                for value in values:
                    lit = Lit(src, 0, 0, [value], node.line)
                    src.lits.append(lit)
                    self.exact[value].append(lit)

    # -- where a string takes effect

    def sites(self, lit):
        """(source, line) where a literal takes effect: itself, or where the constant or field holding it is used."""
        if lit.decl is None:
            return [(lit.src, lit.line)]
        key = (lit.src.rel, lit.decl_offset)
        if key not in self._uses:
            self._uses[key] = self._icon_field_uses(lit) if lit.decl_kind == "icon" else self._const_uses(lit)
        return self._uses[key]

    def _const_uses(self, lit):
        name, result = lit.decl, []
        ambiguous = self.decl_count[name] > 1
        owner = owner_of(lit.src, lit.decl_offset)
        pattern = re.compile(r"\b%s\b" % name)
        for src in self.token_files.get(name, ()):
            for m in pattern.finditer(src.code):
                if src is lit.src and m.start() == lit.decl_offset:
                    continue
                line_start = src.code.rfind("\n", 0, m.start()) + 1
                if src.code[line_start:m.start()].lstrip().startswith(("import ", "package ")):
                    continue
                before = src.code[max(0, m.start() - 120):m.start()]
                qualifier = re.search(r"(\w+)\s*\.\s*(?:Companion\s*\.\s*)?$", before)
                if ambiguous:
                    if qualifier and qualifier.group(1) not in (owner, "this", "Companion"):
                        continue
                    if src is not lit.src and not qualifier:
                        same_package = owner is None and src.package == lit.src.package
                        if not imports_member(src, owner, name) and not same_package:
                            continue
                result.append((src, src.line_of(m.start())))
        return result

    def _icon_field_uses(self, lit):
        """Uses of `Icon Name = load("...")` in class Owner: Owner.Name, or Name where Owner.* or Owner.Name is imported."""
        owner, name, result = owner_of(lit.src, lit.decl_offset), lit.decl, []
        if owner is None:
            return [(lit.src, lit.line)]
        qualified = re.compile(r"\b%s\s*\.\s*%s\b" % (re.escape(owner), re.escape(name)))
        bare = re.compile(r"(?<![\w.])%s\b" % re.escape(name))
        for src in self.token_files.get(name, set()) | {s for s in self.xmls if name in s.raw}:
            text = src.code if src.ext in CODE_EXT else src.raw
            pattern = bare if src.ext in CODE_EXT and src is not lit.src and imports_member(src, owner, name) \
                else qualified
            for m in pattern.finditer(text):
                line_start = text.rfind("\n", 0, m.start()) + 1
                if not text[line_start:m.start()].lstrip().startswith("import "):
                    result.append((src, src.line_of(m.start())))
        return result

    def exact_sites(self, value, exclude=None):
        """Sites of every literal equal to value, and the literals that hold it in unused constants."""
        sites, dead = [], []
        for lit in self.exact.get(value, ()):
            if exclude and exclude(lit):
                continue
            found = self.sites(lit)
            sites.extend(found)
            if not found:
                dead.append(lit)
        return sites, dead

    def resolve(self, expr, src):
        """Values of a key expression: a literal at a known offset, or an ALL_CAPS constant (maybe qualified)."""
        expr = expr.strip()
        segments = [s for s in re.split(r"\s*\.\s*", expr) if s and s != "Companion"]
        if not segments or not re.fullmatch(r"[A-Z][A-Z0-9_]*", segments[-1]):
            return []
        name = segments[-1]
        decls = [d for d in self.const_decls.get(name, ()) if d.value is not None]
        if len(segments) > 1:
            decls = [d for d in decls if owner_of(d.src, d.decl_offset) == segments[-2]] or decls
        else:
            local = [d for d in decls if d.src is src]
            decls = local or decls
        return [d.value for d in decls]

    def lit_at(self, src, offset):
        for lit in src.lits:
            if lit.start == offset:
                return lit
        return None

    def raw_mentions(self, needle, skip=lambda s: False, limit=2):
        """Files whose raw text contains needle, comments and docs included."""
        found = []
        for src in self.sources:
            if not src.raw or needle not in src.raw or skip(src):
                continue
            if src.ext == ".properties" and not any(
                    needle in line for line in src.raw.splitlines() if not line.lstrip().startswith(("#", "!"))):
                continue  # only in example comments of a bundle
            if src.raw:
                found.append(src)
                if len(found) >= limit:
                    break
        return found


class Dynamic:
    """Literals that may build a name: template parts, concatenated literals, String.format patterns, prefixes."""

    def __init__(self, repo):
        self.patterns = []  # (prefix, suffix, lit), from main sources only
        for src in repo.code:
            if src.test:
                continue
            for lit in src.lits:
                parts = lit.parts
                if len(parts) > 1:
                    parts = self.splice_constants(repo, lit)
                    if len(parts) == 1:  # every expression was a constant: as good as a literal
                        whole = Lit(lit.src, lit.start, lit.end, parts, lit.line)
                        whole.decl, whole.decl_offset, whole.decl_kind = lit.decl, lit.decl_offset, lit.decl_kind
                        repo.exact[parts[0]].append(whole)
                        continue
                if len(parts) > 1:
                    self.patterns.append((parts[0], parts[-1], lit))
                    continue
                value = parts[0]
                if not value or re.search(r"\s", value):
                    continue
                pieces = re.split(r"%(?:\d+\$)?[sd]|\{\d+}", value)
                if len(pieces) > 1:
                    self.patterns.append((pieces[0], pieces[-1], lit))
                    continue
                if lit.next == "+" or (len(value) >= 4 and value[-1] in "._-/"):
                    self.patterns.append((value, "", lit))
                if lit.prev == "+":
                    self.patterns.append(("", value, lit))

    @staticmethod
    def splice_constants(repo, lit):
        """Template parts with the constants of `"$PREFIX.$extension"` replaced by their values: ["task.", ""]."""
        merged = [lit.parts[0]]
        for expr, part in zip(lit.exprs, lit.parts[1:]):
            values = repo.resolve(expr, lit.src) if re.fullmatch(r"[\w.]+", expr) else []
            if len(set(values)) == 1:
                merged[-1] += values[0] + part
            else:
                merged.append(part)
        return merged

    def match(self, name, accept):
        for prefix, suffix, lit in self.patterns:
            if len(name) > len(prefix) + len(suffix) and name.startswith(prefix) and name.endswith(suffix) \
                    and accept(prefix, suffix):
                return prefix, suffix, lit
        return None


def describe_dynamic(found):
    prefix, suffix, lit = found
    shape = f"{prefix}…{suffix}" if suffix else f"{prefix}…"
    if not prefix:
        shape = f"…{suffix}"
    return f"may be built as `{shape}` at {lit.where()}"


# ---------------------------------------------------------------------------------------------------------------
# Findings


@dataclass
class Finding:
    category: str
    status: str
    module: str
    file: str
    line: int
    name: str
    confidence: str
    note: str = ""


def classify_sites(sites):
    """'main' if a main source uses it, 'tests-only' if only tests, None if nothing."""
    if not sites:
        return None
    return "main" if any(not src.test for src, _ in sites) else "tests-only"


def test_note(sites, limit=2):
    shown = sorted({f"{src.rel}:{line}" for src, line in sites})
    more = f" (+{len(shown) - limit})" if len(shown) > limit else ""
    return "used by " + ", ".join(shown[:limit]) + more


def descriptor_walk(repo, main_only=True):
    for src in repo.descriptors:
        if main_only and src.test:
            continue
        yield src, src.xml


# -- 1. message bundle keys


def parse_properties(raw):
    entries, lines, i = [], raw.split("\n"), 0
    while i < len(lines):
        start = i
        line = lines[i].lstrip()
        i += 1
        if not line or line[0] in "#!":
            continue
        while re.search(r"(?<!\\)(\\\\)*\\$", line.rstrip("\r")) and i < len(lines):
            line = line.rstrip("\r")[:-1] + lines[i].lstrip()
            i += 1
        m = re.match(r"((?:\\.|[^=:\s\\])+)\s*[=:]?\s*(.*)", line, re.S)
        if m:
            entries.append((re.sub(r"\\(.)", r"\1", m.group(1)), start + 1, m.group(2)))
    return entries


def localized_path(rel):
    """(language, path in the base resources) of a file in hs-localization: ("zh/CN", "messages/X.properties")."""
    m = re.match(r"^.*?/resources/localization/([a-z]{2}(?:/[A-Z]{2})?)/(.*)$", rel)
    return (m.group(1), m.group(2)) if m else ("", rel)


def resource_path(rel):
    """Path of a main resource relative to its resources root, or None."""
    if any(part in TEST_DIRS for part in rel.split("/")) or "/resources/" not in rel:
        return None
    head, tail = rel.split("/resources/", 1)
    if "/src/" in head + "/":
        return None
    return tail


def convention_keys(repo):
    """Bundle keys the platform reads by convention from registrations: key -> [(source, line, how)]."""
    keys = collections.defaultdict(list)
    for src in repo.descriptors:
        for node in src.xml.walk():
            ident = node.attrs.get("id")
            if node.tag == "action" and ident:
                for suffix in ("text", "description"):
                    keys[f"action.{ident}.{suffix}"].append((src, node.line, "action registration"))
                for child in node.children:
                    if child.tag == "override-text" and child.attrs.get("place"):
                        keys[f"action.{ident}.{child.attrs['place']}.text"].append((src, child.line, "override-text"))
            elif node.tag == "group" and ident:
                for suffix in ("text", "description"):
                    keys[f"group.{ident}.{suffix}"].append((src, node.line, "group registration"))
            elif node.tag == "toolWindow" and ident:
                keys["toolwindow.stripe." + ident.replace(" ", "_")].append((src, node.line, "tool window stripe"))
            elif node.tag == "advancedSetting" and ident:
                for suffix in ("", ".description", ".trailingLabel"):
                    keys[f"advanced.setting.{ident}{suffix}"].append((src, node.line, "advanced setting"))
    return keys


def bundle_keys(repo, findings):
    conventions = convention_keys(repo)
    base_bundles, localized = {}, []
    for src in repo.sources:
        if src.ext != ".properties":
            continue
        if LOCALIZATION in src.rel:
            localized.append(src)
        elif resource_path(src.rel) is not None:
            base_bundles[resource_path(src.rel)] = src

    base_keys = {path: {k for k, _, _ in parse_properties(src.raw)} for path, src in base_bundles.items()}
    translations = collections.Counter()
    orphans = collections.defaultdict(list)  # (bundle, key or None) -> [(language, source, line, key count)]
    for src in localized:
        language, path = localized_path(src.rel)
        entries = parse_properties(src.raw)
        if path not in base_keys:
            orphans[(path, None)].append((language, src, 1, len(entries)))
            continue
        for key, line, _ in entries:
            translations[(path, key)] += 1
            if key not in base_keys[path]:
                orphans[(path, key)].append((language, src, line, 1))
    for (path, key), places in sorted(orphans.items(), key=lambda kv: (kv[0][0], kv[0][1] or "")):
        _, src, line, count = places[0]
        languages = ", ".join(p[0] for p in places)
        if key is None:
            what = f"{max(p[3] for p in places)} keys" if any(p[3] for p in places) else "empty"
            findings.append(Finding("bundle-key", "orphan-translation", src.module, src.rel, line, path, "high",
                                    f"translations ({languages}) of a bundle that no longer exists ({what})"))
        elif key in conventions:
            s, ln, how = conventions[key][0]
            findings.append(Finding("bundle-key", "orphan-translation", src.module, src.rel, line, key, "medium",
                                    f"translated ({languages}), {path} lacks it; the platform still reads it for the "
                                    f"{how} at {s.rel}:{ln}, so it may translate a text the action sets in code"))
        else:
            findings.append(Finding("bundle-key", "orphan-translation", src.module, src.rel, line, key, "high",
                                    f"translated ({languages}), {path} lacks it"))

    def not_properties(src):
        return src.ext == ".properties"

    def accept(prefix, suffix):
        return len(prefix) >= 4 or ("." in suffix and len(suffix) >= 5)

    for path, src in sorted(base_bundles.items()):
        for key, line, _ in parse_properties(src.raw):
            sites, dead = repo.exact_sites(key)
            sites += [(s, ln) for s, ln, _ in conventions.get(key, ())]
            used = classify_sites(sites)
            n_tr = translations[(path, key)]
            tr_note = f"; {n_tr} translations to remove with it" if n_tr else ""
            if used == "main":
                continue
            dyn = repo.dynamic.match(key, accept)
            if dyn:
                rest = key[len(dyn[0]):len(key) - len(dyn[1])]
                rest_sites = [s for lit in repo.exact.get(rest, ()) for s in repo.sites(lit)]
                if ("." in rest or len(rest) >= 6) and classify_sites(rest_sites) == "main":
                    continue  # prefix/suffix + a literal that completes the key, like "mac.$key" with "body.font"
                if not dyn[2].src.test:
                    note = describe_dynamic(dyn) + ("; also " + test_note(sites) if used else "")
                    findings.append(Finding("bundle-key", "maybe-dynamic", src.module, src.rel, line, key, "low", note))
                    continue
            if used == "tests-only":
                findings.append(Finding("bundle-key", "tests-only", src.module, src.rel, line, key, "medium",
                                        test_note(sites) + tr_note))
                continue
            if dead:
                note = "only in unused constant " + ", ".join(f"{d.decl} ({d.where()})" for d in dead[:2])
                findings.append(Finding("bundle-key", "unused", src.module, src.rel, line, key, "high", note + tr_note))
                continue
            mentions = repo.raw_mentions(key, skip=not_properties)
            if mentions:
                note = "mentioned in " + ", ".join(m.rel for m in mentions) + " (comment, doc or a longer string)"
                findings.append(Finding("bundle-key", "unused", src.module, src.rel, line, key, "medium", note + tr_note))
            else:
                findings.append(Finding("bundle-key", "unused", src.module, src.rel, line, key, "high", tr_note[2:]))


# -- 2. resource files

VARIANT = re.compile(r"(?:_dark|@2x|@\d+x\d+|_stroke|_selected)+(?=\.[^.]+$)")
LICENSE_LIKE = re.compile(r"(^|/)(LICENSE|README)[^/]*$|\.LICENSE(\.md)?$", re.I)


def icon_mappings(repo):
    """New-UI icon path -> old icon paths, from every *IconMappings.json, with where each entry is."""
    mapping = {}
    for src in repo.sources:
        if not src.rel.endswith("IconMappings.json") or src.test:
            continue
        try:
            data = json.loads(src.raw)
        except ValueError:
            continue

        def flatten(prefix, value):
            if isinstance(value, dict):
                for k, v in value.items():
                    flatten(f"{prefix}/{k}" if prefix else k, v)
            else:
                olds = value if isinstance(value, list) else [value]
                name = prefix.rsplit("/", 1)[-1]
                line = next((i + 1 for i, text in enumerate(src.raw.split("\n")) if f'"{name}"' in text), 1)
                mapping[prefix] = (olds, src, line)

        flatten("", data)  # the top-level keys are the first path segments: {"icons": {"org": ...}}
    return mapping


def needle_regex(needle):
    return re.compile(r"(?<![\w\-@])" + re.escape(needle) + r"(?![\w\-@])")


class ResourceSearch:
    """Path and name lookups over code literals, XML values and text resources, with where each one takes effect."""

    def __init__(self, repo):
        self.repo = repo
        self.lit_text = {}
        for src in repo.code + repo.xmls:
            if src.lits:
                self.lit_text[src] = "\n".join("\x00".join(lit.parts) for lit in src.lits)
        self.text_files = [s for s in repo.texts
                           if not s.rel.endswith(("IconMappings.json", "icon-robots.txt")) and LOCALIZATION not in s.rel]

    def find(self, needle, self_rel):
        regex = needle_regex(needle)
        sites, dead = [], []
        for src, text in self.lit_text.items():
            if needle not in text or not regex.search(text):
                continue
            for lit in src.lits:
                joined = "\x00".join(lit.parts)
                if needle in joined and regex.search(joined):
                    found = self.repo.sites(lit)
                    sites.extend(found)
                    if not found:
                        dead.append(lit)
        for src in self.text_files:
            if src.rel != self_rel and needle in src.raw and regex.search(src.raw):
                sites.append((src, src.line_of(regex.search(src.raw).start())))
        return sites, dead


TEMPLATE_CALL = re.compile(r"\b(getInternalTemplateText|getInternalTemplate|createFromInternalTemplateOrFromDisk|"
                           r"TemplateFileInfo)\s*\(")
TEMPLATE_ARG = {"getInternalTemplateText": 0, "getInternalTemplate": 0, "createFromInternalTemplateOrFromDisk": 2,
                "TemplateFileInfo": 0}
TEMPLATE_NAME_OVERRIDE = re.compile(r"\b(?:fun|val)\s+\w*[Tt]emplateName\b[^=\n{]*=\s*([^\n]+)")


def split_args(code, open_paren):
    """Top-level arguments of the call whose `(` is at open_paren."""
    args, depth, start = [], 0, open_paren + 1
    for i in range(open_paren, min(len(code), open_paren + 2000)):
        c = code[i]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                args.append(code[start:i])
                return args
        elif c == "," and depth == 1:
            args.append(code[start:i])
            start = i + 1
    return args


class TemplateNames:
    """File template names passed in code as expressions this script can't resolve to a literal.

    `const val MAIN_RS = RsConstants.MAIN_RS_FILE` names main.rs.ft through another plugin's constant: an ALL_CAPS
    name that reads as the template name (MAIN_RS, MAIN_RS_FILE -> main.rs) counts as a reference to it. Other
    unresolved names (`Sbt.PropertiesFile()`) only lower the confidence of the templates of that module."""

    def __init__(self, repo):
        self.external, self.unresolved = set(), collections.defaultdict(list)
        for src in repo.code:
            if src.test:
                continue
            exprs = []
            for m in TEMPLATE_CALL.finditer(src.code):
                args = split_args(src.code, m.end() - 1)
                if len(args) > TEMPLATE_ARG[m.group(1)]:
                    exprs.append((args[TEMPLATE_ARG[m.group(1)]], m.start()))
            exprs += [(m.group(1), m.start(1)) for m in TEMPLATE_NAME_OVERRIDE.finditer(src.code)]
            for expr, offset in exprs:
                expr = expr.strip()
                if not expr or expr.startswith('"') or "=" in expr or re.match(r"[a-z]", expr):
                    continue  # a literal, a named argument, or a parameter or variable (`templateName`, `info.name`)
                idents = re.findall(r"[A-Za-z_]\w*", expr)
                last = idents[-1] if idents else ""
                if re.fullmatch(r"[A-Z][A-Z0-9_]*", last) and repo.resolve(expr, src):
                    continue
                name = re.sub(r"_(FILE|FILE_NAME|TEMPLATE|TEMPLATE_NAME|NAME)$", "", last).lower().replace("_", ".")
                self.external.add(name)
                self.unresolved[src.module].append(f"`{expr[:40]}` ({src.rel}:{src.line_of(offset)})")

    def unresolved_for(self, module):
        return self.unresolved.get(module, [])


def resources(repo, findings):
    search = ResourceSearch(repo)
    templates = TemplateNames(repo)
    mapping = icon_mappings(repo)
    groups = collections.defaultdict(list)
    all_paths = set()
    localized = []
    for src in repo.sources:
        rp = resource_path(src.rel)
        if rp is None:
            continue
        if LOCALIZATION in src.rel:
            localized.append(src)
            continue
        all_paths.add(rp)
        if src.ext == ".properties" or (src.ext == ".xml" and src.xml is not None and src.xml.tag == "idea-plugin"):
            continue
        if LICENSE_LIKE.search(rp) or rp.endswith("icon-robots.txt") or rp.startswith("META-INF/pluginIcon"):
            continue
        root = src.rel[:-len(rp)]
        groups[(root, VARIANT.sub("", rp))].append((src, rp))

    def accept_for(path):
        base = path.rsplit("/", 1)[-1]

        def accept(prefix, suffix):
            return ("/" in prefix and len(prefix) >= 4) or (len(prefix) >= 4 and base.startswith(prefix.lstrip("/")))
        return accept

    status = {}

    def evaluate(key, members):
        root, base_rp = key
        if base_rp.startswith("META-INF/services/"):
            return services_file(repo, members[0][0])
        names = {base_rp} | {rp for _, rp in members}
        needles = set(names)
        for rp in names:
            stem = rp.rsplit(".", 1)[0]
            if "/" in stem and len(stem) >= 8:
                needles.add(stem)
        sites, dead, how = [], [], "path"
        for needle in sorted(needles):
            s, d = search.find(needle, members[0][0].rel)
            sites += s
            dead += d
        if base_rp.endswith(".ft"):
            name = base_rp.rsplit("/", 1)[-1][:-3]
            s, d = repo.exact_sites(name)
            sites += s
            dead += d
        if not sites:
            how = "file name"
            for rp in names:
                s, d = search.find(rp.rsplit("/", 1)[-1], members[0][0].rel)
                sites += s
                dead += d
        used = classify_sites(sites)
        if used == "main":
            return used, sites, how, dead, None
        if base_rp.endswith(".ft") and base_rp.rsplit("/", 1)[-1][:-3] in templates.external:
            return "main", [], "external constant", [], None
        dyn = None
        for rp in sorted(names):
            target = rp[:-3] if rp.endswith(".ft") else rp
            dyn = repo.dynamic.match("/" + target, accept_for(target)) or repo.dynamic.match(target, accept_for(target)) \
                or repo.dynamic.match(target.rsplit("/", 1)[-1], accept_for(target))
            if dyn and dyn[2].src.test:
                dyn = None
            if dyn:
                break
        return used, sites, how, dead, dyn

    def report(key, members, result, extra="", mapped_from_unused=False):
        used, sites, how, dead, dyn = result
        files = sorted(members, key=lambda m: m[1])
        variants = f" (+{len(files) - 1} variants)" if len(files) > 1 else ""
        src, rp = files[0]
        name = key[1] + variants
        if used == "main":
            return
        unresolved = templates.unresolved_for(src.module) if key[1].endswith(".ft") else []
        also = "; also " + test_note(sites) if used == "tests-only" else ""
        if dyn:
            findings.append(Finding("resource", "maybe-dynamic", src.module, src.rel, 0, name, "low",
                                    describe_dynamic(dyn) + also + extra))
        elif unresolved:
            findings.append(Finding("resource", "maybe-dynamic", src.module, src.rel, 0, name, "low",
                                    "this module passes template names that can't be resolved: " +
                                    ", ".join(unresolved[:3]) + also + extra))
        elif used == "tests-only":
            if key[1].endswith(".ft"):
                extra += "; tests name a file like the template: maybe the generated file, not the template"
            findings.append(Finding("resource", "tests-only", src.module, src.rel, 0, name, "medium",
                                    test_note(sites) + extra))
        elif used == "stale":
            findings.append(Finding("resource", "unused", src.module, src.rel, 0, name, "high",
                                    "an implementation class it lists doesn't exist" + extra))
        else:
            if dead:
                holders = sorted({f"{'icon field' if d.decl_kind == 'icon' else 'constant'} {d.decl} ({d.where()})"
                                  for d in dead})
                note = "only in unused " + ", ".join(holders[:2])
                confidence = "high"
            elif mapped_from_unused:
                note, confidence = "", "high"
            else:
                stem = key[1].rsplit("/", 1)[-1].rsplit(".", 1)[0]
                mentions = repo.raw_mentions(stem, skip=lambda s: s.rel in {m[0].rel for m in members}
                                             or s.rel.endswith("IconMappings.json"))
                note = ("name mentioned in " + ", ".join(m.rel for m in mentions)) if mentions else ""
                confidence = "medium" if mentions else "high"
            findings.append(Finding("resource", "unused", src.module, src.rel, 0, name, confidence,
                                    (note + extra).lstrip("; ")))

    expui = {}
    for key, members in sorted(groups.items()):
        if "/expui/" in "/" + key[1]:
            expui[key] = members
            continue
        status[key[1]] = evaluate(key, members)
        report(key, members, status[key[1]])

    # New-UI icons are used through the mapping: when the old icon they replace is used
    for key, members in sorted(expui.items()):
        result = evaluate(key, members)
        if result[0] != "main":
            entry = next((mapping[rp] for _, rp in members if rp in mapping), None) or mapping.get(key[1])
            if entry:
                olds = [VARIANT.sub("", old) for old in entry[0]]
                old_status = [status.get(old, (None,))[0] for old in olds]
                if "main" in old_status:
                    continue
                missing = [old for old in olds if old not in all_paths]
                if "tests-only" in old_status:
                    result = ("tests-only", [], "mapping", [], None)
                    extra = "; new-UI icon of " + ", ".join(olds) + ", which only tests use"
                elif missing:
                    result = (None, [], "mapping", [], None)
                    extra = "; mapped to " + ", ".join(missing) + ", which doesn't exist: the new UI never shows it"
                else:
                    result = (None, [], "mapping", [], None)
                    extra = "; new-UI icon of " + ", ".join(olds) + ", which nothing uses"
                report(key, members, result, extra, mapped_from_unused=True)
                continue
            report(key, members, result, "; not in any *IconMappings.json")

    for new, (olds, src, line) in sorted(mapping.items()):
        for path in [new] + olds:
            if path not in all_paths:
                findings.append(Finding("resource", "stale-mapping", src.module, src.rel, line, path, "high",
                                        f"mapping {new} -> {', '.join(olds)}: {path} doesn't exist"))

    orphans = collections.defaultdict(list)
    for src in localized:
        language, path = localized_path(src.rel)
        if src.ext != ".properties" and path not in all_paths:
            orphans[path].append((language, src))
    for path, places in sorted(orphans.items()):
        findings.append(Finding("resource", "orphan-translation", places[0][1].module, places[0][1].rel, 0, path, "high",
                                f"translations ({', '.join(p[0] for p in places)}) of a resource no module has"))


def services_file(repo, src):
    """META-INF/services/<interface>: used if the interface is loaded and the implementations exist."""
    interface = src.rel.rsplit("/", 1)[-1]
    simple = simple_name(interface)
    loaded = re.compile(r"\b%s\s*(?:::\s*class\s*\.\s*java|\.\s*class)\b" % re.escape(simple))
    sites = [(s, s.line_of(m.start())) for s in repo.token_files.get(simple, ())
             for m in [loaded.search(s.code)] if m]
    missing = [impl for impl in src.raw.split() if impl and not repo.class_files.get(simple_name(impl))]
    if missing:
        return "stale", [], "", [], None
    return classify_sites(sites), sites, "class", [], None


# -- 3. actions and groups


@dataclass
class ActionDef:
    id: str
    kind: str
    src: Source
    line: int
    cls: str = ""
    internal: bool = False
    shortcut: bool = False


GET_ACTION_BEFORE = re.compile(r"\b(?:getAction|getActionOrStub|getActionShortcuts|getShortcutSet|getKeyboardShortcut|"
                               r"getFirstKeyboardShortcutText|getActionOrNull)\s*\(\s*$")


def actions(repo, findings):
    defs, parents = {}, collections.defaultdict(set)

    def visit(node, src, parent_group):
        for child in node.children:
            if child.tag in ("action", "group"):
                ident = child.attrs.get("id")
                if ident:
                    d = defs.get(ident) or ActionDef(ident, child.tag, src, child.line)
                    defs.setdefault(ident, d)
                    d.cls = child.attrs.get("class", d.cls)
                    d.internal = d.internal or child.attrs.get("internal") == "true"
                    d.shortcut = d.shortcut or "use-shortcut-of" in child.attrs
                    if parent_group:
                        parents[ident].add(parent_group)
                    for sub in child.children:
                        if sub.tag == "add-to-group" and sub.attrs.get("group-id"):
                            parents[ident].add(sub.attrs["group-id"])
                        elif sub.tag in ("keyboard-shortcut", "mouse-shortcut"):
                            d.shortcut = True
                if child.tag == "group":
                    visit(child, src, ident or parent_group)
            elif child.tag == "reference":
                ref = child.attrs.get("ref") or child.attrs.get("id")
                if ref:
                    if parent_group:
                        parents[ref].add(parent_group)
                    for sub in child.children:
                        if sub.tag == "add-to-group" and sub.attrs.get("group-id"):
                            parents[ref].add(sub.attrs["group-id"])

    for src, root in descriptor_walk(repo):
        for node in root.walk():
            if node.tag == "actions":
                visit(node, src, None)

    def id_sites(ident):
        """Code literals, and ids in message texts and HTML: <shortcut actionId="..."/>, action:// links."""
        sites, dead = repo.exact_sites(ident, exclude=lambda lit: lit.src.ext == ".xml")
        bounded = re.compile(r"(?<![\w.])%s(?![\w.-])" % re.escape(ident))
        for src in repo.texts:
            if src.ext not in (".properties", ".html") or ident not in src.raw or LOCALIZATION in src.rel:
                continue
            if src.ext == ".properties":
                for _, line, value in parse_properties(src.raw):
                    if bounded.search(value):
                        sites.append((src, line))
            elif bounded.search(src.raw):
                sites.append((src, src.line_of(bounded.search(src.raw).start())))
        return sites, dead

    referenced = {ident: id_sites(ident) for ident in defs}
    shown = set()
    changed = True
    while changed:
        changed = False
        for ident in defs:
            if ident in shown:
                continue
            for parent in parents.get(ident, ()):
                if parent not in defs or parent in shown or classify_sites(referenced[parent][0]) == "main":
                    shown.add(ident)
                    changed = True
                    break

    for ident, d in sorted(defs.items()):
        sites, dead = referenced[ident]
        used = classify_sites(sites)
        empty = d.cls.endswith("EmptyAction")
        if ident in shown or used == "main" or (d.shortcut and not empty):
            continue
        cls = simple_name(d.cls) if d.cls else ""
        notes = []
        if cls:
            users = {s.rel for s in repo.token_files.get(cls, ()) if s not in repo.class_files.get(cls, ())
                     and not s.test}
            if users:
                notes.append(f"class {cls} is used directly in {len(users)} file(s), e.g. {sorted(users)[0]}")
        if dead:
            notes.append("id only in unused constant " + ", ".join(f"{x.decl} ({x.where()})" for x in dead[:1]))
        if used == "tests-only":
            notes.insert(0, test_note(sites))
        if d.kind == "group":
            status = "tests-only" if used == "tests-only" else "never-shown"
        else:
            status = "tests-only" if used == "tests-only" else "not-in-menu"
            if empty:
                notes.append("an EmptyAction holding a shortcut: useless unless code reads its shortcut")
            elif d.internal:
                notes.append("internal: in Find Action only in internal mode")
            else:
                notes.append("still in Find Action")
        findings.append(Finding("action", status, d.src.module, d.src.rel, d.line, ident,
                                "medium" if any("used directly" in n for n in notes) else "high", "; ".join(notes)))

    # Ids that code looks up but nothing registers
    seen = set()
    for src in repo.code:
        for lit in src.lits:
            value = lit.value
            if not value or not value.startswith(OUR_NS + ".") or value in defs:
                continue
            before = src.code[max(0, lit.start - 80):lit.start]
            if not (GET_ACTION_BEFORE.search(before) or (lit.decl and lit.decl.endswith("ACTION_ID"))):
                continue
            if (value, src.rel) in seen:
                continue
            seen.add((value, src.rel))
            findings.append(Finding("action", "unregistered", src.module, src.rel, lit.line, value, "high",
                                    "test code" if src.test else "getAction returns null for it"))


# -- 4. extension points


def extension_impls(repo):
    """EP name -> [(source, line)] of every XML extension, main and test descriptors."""
    impls = collections.defaultdict(list)
    for src in repo.descriptors:
        for node in src.xml.walk():
            if node.tag != "extensions":
                continue
            ns = node.attrs.get("defaultExtensionNs") or node.attrs.get("xmlns") or ""
            for child in node.children:
                impls[f"{ns}.{child.tag}" if ns else child.tag].append((src, child.line))
    return impls


EP_READ_BEFORE = re.compile(r"(?:ExtensionPointName(?:\s*\.\s*create)?(?:\s*<[^()]*>)?|LanguageExtension(?:\s*<[^()]*>)?|"
                            r"KeyedExtensionCollector(?:\s*<[^()]*>)?|FileTypeExtension(?:\s*<[^()]*>)?|"
                            r"ClassExtension(?:\s*<[^()]*>)?|ProjectExtensionPointName(?:\s*<[^()]*>)?)\s*\(\s*$")


def extension_points(repo, findings):
    declared = {}
    for src, root in descriptor_walk(repo):
        for node in root.walk():
            if node.tag == "extensionPoint":
                name = node.attrs.get("qualifiedName") or ("org.hyperskill.academy." + node.attrs.get("name", ""))
                declared[name] = (src, node.line, node.attrs.get("interface") or node.attrs.get("beanClass", ""))
    impls = extension_impls(repo)
    for name, (src, line, _) in sorted(declared.items()):
        sites, dead = repo.exact_sites(name, exclude=lambda lit: lit.src.ext == ".xml")
        read = classify_sites(sites)
        implemented = classify_sites(impls.get(name, []))
        if read != "main":
            note = test_note(sites) if read == "tests-only" else ""
            if dead:
                note = "name only in unused constant " + ", ".join(f"{d.decl} ({d.where()})" for d in dead[:1])
            if implemented == "main":
                note = (note + "; " if note else "") + "implemented in XML, so those extensions are dead too"
            findings.append(Finding("extension-point", "tests-only" if read == "tests-only" else "never-read",
                                    src.module, src.rel, line, name, "high", note))
        if implemented != "main":
            note = test_note(impls[name]).replace("used by", "implemented by") if implemented == "tests-only" else ""
            if read == "main":
                test_sites = [s for s in sites if s[0].test]
                note = (note + "; " if note else "") + "read in code, which always gets no extensions"
                if test_sites:
                    note += "; tests use it too (they may register extensions in code), e.g. " + \
                            f"{test_sites[0][0].rel}:{test_sites[0][1]}"
            findings.append(Finding("extension-point", "no-implementation", src.module, src.rel, line, name,
                                    "medium" if implemented else "high", note))
    seen = set()
    for src in repo.code:
        for lit in src.lits:
            value = lit.value
            if not value or not value.startswith(OUR_NS + ".") or value in declared or value in seen:
                continue
            before = src.code[max(0, lit.start - 120):lit.start]
            if EP_READ_BEFORE.search(before) or (lit.decl and re.search(r"(?:^|_)EP(?:_|$)", lit.decl)):
                seen.add(value)
                impl = impls.get(value)
                note = "implemented at " + impl[0][0].rel if impl else "nothing implements it either"
                findings.append(Finding("extension-point", "undeclared", src.module, src.rel, lit.line, value, "high",
                                        note))
    for name, places in sorted(impls.items()):
        if name.startswith(OUR_NS + ".") and name not in declared:
            src, line = places[0]
            findings.append(Finding("extension-point", "undeclared", src.module, src.rel, line, name, "high",
                                    "implemented in XML, but no descriptor declares this EP"))


# -- 5. registry keys and experimental features

REGISTRY_CALL = re.compile(r"\b(?:Registry|RegistryManager\s*\.\s*getInstance\(\s*\))\s*\.\s*"
                           r"(?:`is`|is|get|intValue|stringValue|doubleValue|booleanValue|getColor)\s*\(\s*")
FEATURE_CALL = re.compile(r"\bisFeatureEnabled\s*\(\s*|\bExperiments\s*\.\s*getInstance\(\s*\)\s*\.\s*"
                          r"(?:isFeatureEnabled|setFeatureEnabled)\s*\(\s*")


def call_args(repo, call_regex):
    """(value, source, line) for the first argument of every matching call, literal or resolved constant."""
    found, unresolved = [], []
    for src in repo.code:
        if not call_regex.search(src.code):
            continue
        for m in call_regex.finditer(src.code):
            arg_start = m.end()
            if src.nocomment[arg_start:arg_start + 1] == '"':
                lit = repo.lit_at(src, arg_start)
                if lit and lit.value is not None:
                    found.append((lit.value, src, src.line_of(arg_start)))
                continue
            em = re.match(r"[\w.]+", src.code[arg_start:])
            if not em:
                continue
            values = repo.resolve(em.group(), src)
            if values:
                found.extend((v, src, src.line_of(arg_start)) for v in values)
            else:
                unresolved.append((em.group(), src, src.line_of(arg_start)))
    return found, unresolved


def registry(repo, findings):
    for tag, kind, call in (("registryKey", "key", REGISTRY_CALL), ("experimentalFeature", "id", FEATURE_CALL)):
        declared = {}
        for src, root in descriptor_walk(repo):
            for node in root.walk():
                if node.tag == tag and node.attrs.get(kind):
                    declared[node.attrs[kind]] = (src, node.line)
        label = "registry key" if tag == "registryKey" else "experimental feature"
        for name, (src, line) in sorted(declared.items()):
            sites, dead = repo.exact_sites(name, exclude=lambda lit: lit.src.ext == ".xml")
            used = classify_sites(sites)
            if used == "main":
                continue
            note = test_note(sites) if used == "tests-only" else ""
            if dead:
                note = "only in unused constant " + ", ".join(f"{d.decl} ({d.where()})" for d in dead[:1])
            findings.append(Finding("registry", "tests-only" if used else "never-read", src.module, src.rel, line,
                                    name, "high", f"{label}; {note}" if note else label))
        reads, _ = call_args(repo, call)
        seen = set()
        for value, src, line in reads:
            if value in declared or value in seen or not value.startswith(OUR_KEY_PREFIXES):
                continue
            seen.add(value)
            findings.append(Finding("registry", "undeclared", src.module, src.rel, line, value, "high",
                                    f"{label} read in code, no descriptor declares it"))


# -- 6. other registrations

NOTIFICATION_CALL = re.compile(r"\bgetNotificationGroup\s*\(\s*|\bNotification\s*\(\s*")
PROPS_READ = {"getValue", "getBoolean", "getInt", "getLong", "getFloat", "isTrueValue", "isValueSet", "getList",
              "getValues"}
PROPS_WRITE = {"setValue", "setList", "setValues", "updateValue"}
PROPS_REMOVE = {"unsetValue"}


def notification_groups(repo, findings):
    declared = {}
    for src, root in descriptor_walk(repo):
        for node in root.walk():
            if node.tag == "notificationGroup" and node.attrs.get("id"):
                declared[node.attrs["id"]] = (src, node.line)
    for name, (src, line) in sorted(declared.items()):
        sites, dead = repo.exact_sites(name, exclude=lambda lit: lit.src.ext == ".xml")
        used = classify_sites(sites)
        if used != "main":
            note = test_note(sites) if used else ("only in unused constant " + dead[0].decl if dead else "")
            findings.append(Finding("registration", "tests-only" if used else "unused", src.module, src.rel, line,
                                    name, "high", "notification group; " + note if note else "notification group"))
    reads, _ = call_args(repo, NOTIFICATION_CALL)

    def normalized(text):
        return re.sub(r"[^a-z0-9]", "", text.lower())

    for value, src, line in reads:
        if value in declared:
            continue
        similar = [d for d in declared if normalized(d) == normalized(value)]
        if similar:
            findings.append(Finding("registration", "unregistered", src.module, src.rel, line, value, "high",
                                    f"notification group not registered; the registered one is '{similar[0]}': "
                                    "getNotificationGroup returns null"))
        else:
            findings.append(Finding("registration", "unregistered", src.module, src.rel, line, value, "medium",
                                    "notification group used in code but not registered here (a platform group?)"))


def services(repo, findings):
    request = r"(?:service|serviceOrNull|serviceIfCreated|getService|getServiceIfCreated)\s*(?:<\s*%s\s*>|\(\s*%s\s*" \
              r"(?:::\s*class|\.\s*class))|:\s*%s\??\s*=\s*(?:\w+\s*\.\s*)?service(?:OrNull|IfCreated)?\s*\(\s*\)"
    for src, root in descriptor_walk(repo):
        for node in root.walk():
            if node.tag not in ("applicationService", "projectService", "moduleService"):
                continue
            fqn = node.attrs.get("serviceInterface") or node.attrs.get("serviceImplementation")
            if not fqn:
                continue
            cls = simple_name(fqn)
            own = repo.class_files.get(cls, set())
            users = [s for s in repo.token_files.get(cls, ()) if s not in own]
            main_users = [s for s in users if not s.test]
            if main_users:
                continue
            self_request = any(re.search(request % (cls, cls, cls), s.code) for s in own)
            if users:
                findings.append(Finding("registration", "tests-only", src.module, src.rel, node.line, fqn, "medium",
                                        f"{node.tag}; requested only by tests, e.g. {users[0].rel}"))
            elif self_request:
                findings.append(Finding("registration", "never-requested", src.module, src.rel, node.line, fqn, "low",
                                        f"{node.tag}; requested only inside its own file: check that helper's callers"))
            else:
                findings.append(Finding("registration", "never-requested", src.module, src.rel, node.line, fqn, "high",
                                        f"{node.tag}; no code outside its own file names {cls}"))


TOPIC_DECL = re.compile(r"\b([A-Z][A-Z0-9_]*|[a-z]\w*)\s*(?::\s*Topic\s*<\s*(\w+)\s*>)?\s*=\s*"
                        r"(?:Topic\s*\.\s*create|Topic|createTopic)\s*(?:<\s*(\w+)\s*>)?\s*\(([^()]*(?:\([^()]*\))?[^()]*)\)")


def listeners(repo, findings):
    topics = collections.defaultdict(list)  # listener interface -> [topic field]
    for src in repo.code:
        for m in TOPIC_DECL.finditer(src.code):
            interface = m.group(2) or m.group(3)
            if not interface:
                cm = re.search(r"(\w+)\s*(?:::\s*class|\.\s*class)", m.group(4))
                interface = cm.group(1) if cm else None
            if interface:
                topics[interface].append(m.group(1))
    published = set()
    for src in repo.code:
        for m in re.finditer(r"\b(?:syncPublisher|asyncPublisher|getPublisher|publisher)\s*\(\s*(?:[\w.]+\.)?(\w+)\s*\)",
                             src.code):
            published.add(m.group(1))
    for src, root in descriptor_walk(repo):
        for node in root.walk():
            if node.tag != "listener" or not node.attrs.get("topic", "").startswith("org.hyperskill."):
                continue
            topic = simple_name(node.attrs["topic"])
            fields = topics.get(topic, [])
            if any(f in published for f in fields):
                continue
            note = (f"topic {topic} has no Topic constant" if not fields else
                    f"nothing publishes {', '.join(fields)}")
            findings.append(Finding("registration", "never-published", src.module, src.rel, node.line,
                                    node.attrs.get("class", ""), "high", f"listener of {topic}: {note}"))


def properties_component(repo, findings):
    reads, writes = collections.defaultdict(list), collections.defaultdict(list)
    removes = collections.defaultdict(list)
    unresolved = 0
    for src in repo.code:
        if "PropertiesComponent" not in src.code:
            continue
        receivers = {"PropertiesComponent"}
        for m in re.finditer(r"\b(?:val|var)\s+(\w+)\s*(?::\s*PropertiesComponent\s*)?=\s*(?:PropertiesComponent\s*\.\s*"
                             r"getInstance|service\s*<\s*PropertiesComponent)", src.code):
            receivers.add(m.group(1))
        for m in re.finditer(r"\b(\w+)\s*:\s*PropertiesComponent\b", src.code):
            receivers.add(m.group(1))
        call = re.compile(r"(?:\bPropertiesComponent\s*\.\s*getInstance\s*\([^()]*\)|\bservice\s*<\s*PropertiesComponent"
                          r"\s*>\s*\(\s*\)|\b(?:%s)\b)\s*\.\s*(\w+)\s*\(\s*" % "|".join(sorted(receivers)))
        for m in call.finditer(src.code):
            method, arg_start = m.group(1), m.end()
            if method not in PROPS_READ | PROPS_WRITE | PROPS_REMOVE:
                continue
            if src.nocomment[arg_start:arg_start + 1] == '"':
                lit = repo.lit_at(src, arg_start)
                values = [lit.value] if lit and lit.value is not None else []
            else:
                em = re.match(r"[\w.]+", src.code[arg_start:])
                values = repo.resolve(em.group(), src) if em else []
            if not values:
                unresolved += 1
                continue
            target = reads if method in PROPS_READ else writes if method in PROPS_WRITE else removes
            for value in values:
                target[value].append((src, src.line_of(arg_start)))
    for key in sorted(set(reads) | set(writes)):
        main_reads = [s for s in reads.get(key, []) if not s[0].test]
        main_writes = [s for s in writes.get(key, []) if not s[0].test]
        ours = re.search(r"hyperskill|edu|academy|stepik|course|task", key, re.I)
        if main_writes and not main_reads:
            src, line = main_writes[0]
            note = "PropertiesComponent key; " + (test_note(reads[key]) if reads.get(key) else "never read")
            if not ours:
                note += "; the name doesn't look like the plugin's: likely written for the platform or another plugin"
            findings.append(Finding("registration", "written-never-read", src.module, src.rel, line, key,
                                    "medium" if ours else "low", note))
        elif main_reads and not main_writes and key not in removes:
            src, line = main_reads[0]
            note = "PropertiesComponent key; the read always gets the default unless another plugin, the platform " \
                   "or an older version writes it"
            if writes.get(key):
                note += "; " + test_note(writes[key]).replace("used", "written")
            findings.append(Finding("registration", "read-never-written", src.module, src.rel, line, key, "medium",
                                    note))
    return unresolved


def theme_keys(repo, findings):
    for src in repo.sources:
        if not src.rel.endswith(".themeMetadata.json") or src.test:
            continue
        try:
            data = json.loads(src.raw)
        except ValueError:
            continue
        lines = src.raw.split("\n")
        for entry in data.get("ui", []):
            key = entry.get("key")
            if not key:
                continue
            sites, dead = repo.exact_sites(key, exclude=lambda lit: lit.src.ext == ".xml")
            used = classify_sites(sites)
            if used == "main":
                continue
            line = next((i + 1 for i, text in enumerate(lines) if f'"{key}"' in text), 0)
            dyn = repo.dynamic.match(key, lambda p, s: len(p) >= 6)
            status = "tests-only" if used else ("maybe-dynamic" if dyn else "unused")
            note = "theme key; " + (test_note(sites) if used else describe_dynamic(dyn) if dyn else
                                    "no code reads it (JBColor.namedColor, UIManager)")
            findings.append(Finding("registration", status, src.module, src.rel, line, key,
                                    "low" if dyn and not used else "high", note))


# ---------------------------------------------------------------------------------------------------------------
# Report


def write_csv(findings, path):
    with open(path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["category", "status", "module", "file", "line", "name", "confidence", "note"])
        for f in findings:
            writer.writerow([f.category, f.status, f.module, f.file, f.line or "", f.name, f.confidence, f.note])


def md_cell(text):
    return str(text).replace("|", "\\|").replace("\n", " ")


def write_md(findings, path, root, extra):
    by_cat = collections.defaultdict(list)
    for f in findings:
        by_cat[f.category].append(f)
    out = ["# Unused resources, bundle keys and registrations", "",
           f"Generated by `scripts/dead-code/unused_resources.py` from `{root.name}`. Static text search: a finding "
           "is a candidate to check, not a verdict. Before removing, search for the name once more, and read "
           "[What it can't decide](#what-it-cant-decide).", "",
           "## Summary", "", "| Category | Status | Count | Means |", "|---|---|---|---|"]
    for cat in CATEGORIES:
        counts = collections.Counter(f.status for f in by_cat.get(cat, []))
        for status, count in sorted(counts.items(), key=lambda kv: STATUS_ORDER.get(kv[0], 99)):
            out.append(f"| {CATEGORY_TITLES[cat]} | {status} | {count} | {STATUS_TEXT.get(status, '')} |")
    out.append("")
    for cat in CATEGORIES:
        items = [f for f in by_cat.get(cat, []) if f.status != "maybe-dynamic"]
        out += [f"## {CATEGORY_TITLES[cat]}", ""]
        if not items:
            out += ["Nothing found.", ""]
            continue
        out += ["| Status | Name | Module | Where | Confidence | Note |", "|---|---|---|---|---|---|"]
        for f in sorted(items, key=lambda f: (STATUS_ORDER.get(f.status, 99), f.module, f.file, f.line)):
            where = f"{f.file}:{f.line}" if f.line else f.file
            out.append(f"| {f.status} | `{md_cell(f.name)}` | {f.module} | {md_cell(where)} | {f.confidence} | "
                       f"{md_cell(f.note)} |")
        out.append("")
    dynamic = [f for f in findings if f.status == "maybe-dynamic"]
    out += ["## Maybe dynamic", "",
            "No literal names these, but a string template, a concatenation, a format pattern or a prefix-like "
            "literal could build them. Check the literal: if it can't produce the name, the item is unused.", ""]
    if dynamic:
        out += ["| Category | Name | Where | Note |", "|---|---|---|---|"]
        for f in sorted(dynamic, key=lambda f: (f.category, f.file, f.line)):
            where = f"{f.file}:{f.line}" if f.line else f.file
            out.append(f"| {f.category} | `{md_cell(f.name)}` | {md_cell(where)} | {md_cell(f.note)} |")
    else:
        out.append("Nothing found.")
    out += ["", "## What it can't decide", "",
            "- **Names built at run time** beyond the shapes above: keys from data (JSON, YAML, enums of a server "
            "response), reflection, string operations other than templates and `+`.",
            "- **References outside this repository**: other plugins or the platform calling an action id, an EP, a "
            "registry key or a `PropertiesComponent` key; the website opening an action through a URL.",
            "- **Transitive use**: a resource referenced only from another unused resource or from unused code counts "
            "as used. Combine with `dead-code-report.md` of `dead_code.py`, which flags the unused code.",
            "- **Action ids built from a prefix** (`\"HyperskillEducational.\" + name`) are not followed; an action "
            "that only such code looks up shows as `not-in-menu`.",
            "- **Tool windows** are not checked: the platform shows a registered tool window whether or not code "
            "looks up its id. Listeners of platform topics, postStartupActivity and other platform-called "
            "registrations are entry points by definition.",
            "- **Services** are judged by their class name: a service requested only through a helper in its own "
            "file is `low` confidence.",
            f"- **`PropertiesComponent` keys** computed at run time are skipped ({extra['props_unresolved']} calls "
            "with an argument that is not a literal or a constant).",
            "- **Same string, different meaning**: a literal equal to a key counts as a use of it even when it means "
            "something else, so short or generic keys may be missed (never reported falsely as unused)."]
    Path(path).write_text("\n".join(out) + "\n", encoding="utf-8")


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=str(ROOT), help="the checkout to analyze (default: this script's)")
    parser.add_argument("--out", help="report directory (default: <root>/build/reports/dead-code)")
    return parser.parse_args()


def main():
    args = parse_args()
    root = Path(args.root).resolve()
    out = Path(args.out) if args.out else root / "build" / "reports" / "dead-code"
    out.mkdir(parents=True, exist_ok=True)
    repo = Repo(root)
    findings = []
    bundle_keys(repo, findings)
    resources(repo, findings)
    actions(repo, findings)
    extension_points(repo, findings)
    registry(repo, findings)
    notification_groups(repo, findings)
    services(repo, findings)
    listeners(repo, findings)
    props_unresolved = properties_component(repo, findings)
    theme_keys(repo, findings)
    findings.sort(key=lambda f: (CATEGORIES.index(f.category), STATUS_ORDER.get(f.status, 99), f.module, f.file,
                                 f.line, f.name))
    write_csv(findings, out / "unused-resources.csv")
    write_md(findings, out / "unused-resources.md", root, {"props_unresolved": props_unresolved})
    counts = collections.Counter((f.category, f.status) for f in findings)
    for (cat, status), count in sorted(counts.items(),
                                       key=lambda kv: (CATEGORIES.index(kv[0][0]), STATUS_ORDER.get(kv[0][1], 99))):
        print(f"{cat:16} {status:20} {count}")
    print(f"wrote {out / 'unused-resources.md'} and {out / 'unused-resources.csv'}")


if __name__ == "__main__":
    sys.exit(main())
