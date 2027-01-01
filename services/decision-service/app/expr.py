"""Combination expression over decision keys, ported from Expr.java. Parsed from the plan's JSON:

    "gpa_ok"                                            Ref (a BOOLEAN decision, or a CHOICE's answer)
    {"op": "ALL_OF" | "ANY_OF", "args": [ ... ]}
    {"op": "NOT", "arg": ... }
    {"op": "EQUALS" | "NOT_EQUALS", "key": "stacking", "value": "NOT_ALLOWED"}
    {"op": "IN", "key": "stacking", "values": ["ALLOWED", "REDUCED"]}
"""

from dataclasses import dataclass

MAX_DEPTH = 6


class ExprError(ValueError):
    pass


@dataclass(frozen=True)
class Ref:
    key: str


@dataclass(frozen=True)
class AllOf:
    args: list["Expr"]


@dataclass(frozen=True)
class AnyOf:
    args: list["Expr"]


@dataclass(frozen=True)
class Not:
    arg: "Expr"


@dataclass(frozen=True)
class Equals:
    key: str
    value: str
    negated: bool


@dataclass(frozen=True)
class In:
    key: str
    values: frozenset[str]


Expr = Ref | AllOf | AnyOf | Not | Equals | In


def collect_keys(expr: Expr, into: set[str]) -> None:
    match expr:
        case Ref(key=key):
            into.add(key)
        case AllOf(args=args) | AnyOf(args=args):
            for arg in args:
                collect_keys(arg, into)
        case Not(arg=arg):
            collect_keys(arg, into)
        case Equals(key=key):
            into.add(key)
        case In(key=key):
            into.add(key)


def parse(node: object, depth: int = 0) -> Expr:
    if depth > MAX_DEPTH:
        raise ExprError("combine expression is too deep")
    if isinstance(node, str):
        return Ref(node.strip())
    if not isinstance(node, dict):
        raise ExprError("combine node must be a key or an object")
    op = str(node.get("op", "")).strip().upper()
    if op in ("ALL_OF", "AND"):
        return AllOf(_parse_args(node.get("args"), depth))
    if op in ("ANY_OF", "OR"):
        return AnyOf(_parse_args(node.get("args"), depth))
    if op == "NOT":
        arg_node = node["arg"] if "arg" in node else _single(node.get("args"))
        return Not(parse(arg_node, depth + 1))
    if op in ("EQUALS", "NOT_EQUALS"):
        return Equals(_text(node.get("key")), _text(node.get("value")), op == "NOT_EQUALS")
    if op == "IN":
        return In(_text(node.get("key")), _values(node.get("values")))
    if op in ("REF", "KEY"):
        return Ref(_text(node.get("key")))
    raise ExprError(f"unknown combine op: {op}")


def _parse_args(args: object, depth: int) -> list[Expr]:
    if not isinstance(args, list) or not args:
        raise ExprError("ALL_OF / ANY_OF need a non-empty args list")
    return [parse(arg, depth + 1) for arg in args]


def _single(args: object) -> object:
    if isinstance(args, list) and len(args) == 1:
        return args[0]
    raise ExprError("NOT needs exactly one argument")


def _text(value: object) -> str:
    if value is None or not str(value).strip():
        raise ExprError("combine node is missing a key or value")
    return str(value).strip()


def _values(values: object) -> frozenset[str]:
    if not isinstance(values, list) or not values:
        raise ExprError("IN needs a non-empty values list")
    return frozenset(_text(v) for v in values)
