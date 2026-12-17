#!/usr/bin/env python3
"""Mama Companion local CLI and MCP stdio gateway client (Python 3 stdlib only)."""
import argparse
import hashlib
import hmac
import json
import os
import secrets
import socket
import struct
import sys


def _key_id(key: bytes) -> bytes:
    return hashlib.sha256(b"gravity-key-id:" + key).digest()[:8]


def _read_exact(stream, n: int) -> bytes:
    buf = stream.read(n)
    return buf if buf is not None else b""


def call(name, arguments=None, port=None, token=None):
    try:
        resolved_port = int(port if port is not None else os.environ["MAMA_PORT"])
        raw_token = token if token is not None else os.environ["MAMA_TOKEN"]
        key = bytes.fromhex(raw_token.strip())
        if len(key) != 32 or not 1 <= resolved_port <= 65535:
            raise ValueError
    except (KeyError, ValueError):
        raise ValueError("Set MAMA_PORT and MAMA_TOKEN (64 hex chars) from Settings -> Local Agent Gateway.") from None

    request = {"name": name, "arguments": {} if arguments is None else arguments}
    data = json.dumps(request, ensure_ascii=False, allow_nan=False).encode()
    if len(data) > 64 * 1024:
        raise ValueError("Request exceeds 64 KiB.")

    with socket.create_connection(("127.0.0.1", resolved_port), timeout=5) as sock:
        nonce = secrets.token_bytes(32)
        sock.sendall(b"GL2" + _key_id(key) + nonce)
        with sock.makefile("rb") as stream:
            tag = _read_exact(stream, 3)
            if tag == b"ERR":
                lb = _read_exact(stream, 4)
                if len(lb) != 4:
                    raise ValueError("Gateway rejected session.")
                return json.loads(_read_exact(stream, struct.unpack(">I", lb)[0]).decode("utf-8"))
            if tag != b"OK!":
                raise ValueError("Session authentication failed.")
            hello = _read_exact(stream, 64)
            if len(hello) != 64:
                raise ValueError("Session authentication failed.")
            challenge = nonce + hello[:32]
            if not hmac.compare_digest(hello[32:], hmac.digest(key, b"server" + challenge, "sha256")):
                raise ValueError("Session authentication failed.")
            proof = hmac.digest(key, b"client" + challenge, "sha256")
            sock.sendall(proof + struct.pack(">I", len(data)) + data)
            sock.settimeout(100)
            body = stream.read()
            if not body:
                raise ValueError("Session closed.")
            return json.loads(body)


def handle_rpc(request):
    if not isinstance(request, dict) or request.get("jsonrpc") != "2.0":
        return rpc_error(None, -32600, "Invalid JSON-RPC request.")
    if "id" not in request:
        return None
    uid = request["id"]
    method = request.get("method")
    params = request.get("params", {})
    if not isinstance(params, dict):
        return rpc_error(uid, -32602, "Expected object parameters.")
    if method == "initialize":
        supported = ("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        v = params.get("protocolVersion")
        result = {
            "protocolVersion": v if v in supported else supported[0],
            "capabilities": {"tools": {}},
            "serverInfo": {"name": "mama-companion", "version": "1.0"},
        }
    elif method == "ping":
        result = {}
    elif method == "tools/list":
        resp = call("discover")
        if not resp["ok"]:
            return rpc_error(uid, -32000, resp["message"])
        result = resp["result"]
    elif method == "tools/call":
        name = params.get("name")
        args = params.get("arguments", {})
        if not isinstance(name, str) or name == "discover" or not isinstance(args, dict):
            return rpc_error(uid, -32602, "Expected tool name and argument object.")
        resp = call(name, args)
        content = resp["result"] if resp["ok"] else resp
        result = {"isError": not resp["ok"], "content": [{"type": "text", "text": json.dumps(content, ensure_ascii=False)}]}
    else:
        return rpc_error(uid, -32601, "Unknown method.")
    return {"jsonrpc": "2.0", "id": uid, "result": result}


def rpc_error(uid, code, message):
    return {"jsonrpc": "2.0", "id": uid, "error": {"code": code, "message": message}}


def serve():
    for line in sys.stdin:
        try:
            req = json.loads(line)
        except ValueError:
            reply = rpc_error(None, -32700, "Invalid JSON.")
        else:
            try:
                reply = handle_rpc(req)
            except (ValueError, OSError) as exc:
                reply = rpc_error(req.get("id"), -32000, str(exc))
        if reply is not None:
            print(json.dumps(reply), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("name", nargs="?", default="discover")
    parser.add_argument("arguments", nargs="?", default="{}")
    args = parser.parse_args()
    if args.name == "mcp":
        serve()
        return 0
    try:
        payload = json.load(sys.stdin) if args.arguments == "-" else json.loads(args.arguments)
        if not isinstance(payload, dict):
            raise ValueError("Arguments must be a JSON object.")
        resp = call(args.name, payload)
    except (ValueError, OSError) as exc:
        resp = {"ok": False, "error": "client", "message": str(exc)}
    print(json.dumps(resp, ensure_ascii=False))
    return 0 if resp["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
