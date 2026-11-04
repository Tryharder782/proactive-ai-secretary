"""Convert acyclic Pydantic schemas to inline Gemini function parameters."""

from copy import deepcopy
from typing import Any

from pydantic import BaseModel


def to_function_parameters(model: type[BaseModel]) -> dict[str, Any]:
    """Inline local references and remove schema titles without changing field names or data."""
    schema = model.model_json_schema()

    def expand(node: Any, active_refs: tuple[str, ...] = ()) -> Any:
        if not isinstance(node, dict):
            return deepcopy(node)
        if "$ref" in node:
            ref = node["$ref"]
            if not ref.startswith("#/$defs/"):
                raise ValueError(f"Unsupported function schema reference: {ref}")
            if ref in active_refs:
                raise ValueError(f"Recursive function schema reference: {ref}")
            target: Any = schema
            for token in ref[2:].split("/"):
                target = target[token.replace("~1", "/").replace("~0", "~")]
            node = {**target, **{key: value for key, value in node.items() if key != "$ref"}}
            return expand(node, (*active_refs, ref))

        result: dict[str, Any] = {}
        for key, value in node.items():
            if key in {"$defs", "title"}:
                continue
            if key in {"properties", "patternProperties", "dependentSchemas"}:
                result[key] = {name: expand(child, active_refs) for name, child in value.items()}
            elif key in {"allOf", "anyOf", "oneOf", "prefixItems"}:
                result[key] = [expand(child, active_refs) for child in value]
            elif key in {"items", "additionalProperties", "contains", "propertyNames", "not", "if", "then", "else"}:
                result[key] = expand(value, active_refs)
            else:
                result[key] = deepcopy(value)
        return result

    return expand(schema)
