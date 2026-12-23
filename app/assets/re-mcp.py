#!/usr/bin/env python3
"""Attc Code reverse-engineering MCP server.

DEX/APK/smali helpers exposed to opencode over stdio JSON-RPC. Pure stdlib
so it runs on a fresh Ubuntu rootfs; optional tools (apktool, baksmali,
smali, apksigner) are used through re_run / re_tools when installed.
"""
import json
import os
import shutil
import struct
import subprocess
import sys
import zipfile

LOG = "/root/attc/re-mcp.log"
MAX_OUT = 20000


def log(text):
    try:
        with open(LOG, "a") as handle:
            handle.write(str(text) + "\n")
    except Exception:
        pass


# ------------------------------------------------------------------- dex

def uleb128(data, off):
    result = 0
    shift = 0
    while off < len(data):
        b = data[off]
        off += 1
        result |= (b & 0x7F) << shift
        if not (b & 0x80):
            break
        shift += 7
    return result, off


def dex_header(data):
    if len(data) < 0x70 or data[:4] != b"dex\n":
        raise ValueError("not a dex file")
    str_size, str_off = struct.unpack_from("<II", data, 0x38)
    type_size, type_off = struct.unpack_from("<II", data, 0x40)
    class_size, class_off = struct.unpack_from("<II", data, 0x60)
    return str_size, str_off, type_size, type_off, class_size, class_off


def read_string(data, str_off, idx):
    off = struct.unpack_from("<I", data, str_off + idx * 4)[0]
    if off <= 0 or off >= len(data):
        return ""
    _, p = uleb128(data, off)
    end = data.find(b"\x00", p)
    if end < 0:
        end = len(data)
    return data[p:end].decode("utf-8", "replace")


def open_dex(path):
    with open(path, "rb") as handle:
        return handle.read()


def dex_classes(path):
    data = open_dex(path)
    str_size, str_off, type_size, type_off, class_size, class_off = dex_header(data)
    out = []
    for i in range(class_size):
        base = class_off + i * 32
        if base + 4 > len(data):
            break
        class_idx = struct.unpack_from("<I", data, base)[0]
        if class_idx >= type_size:
            continue
        str_idx = struct.unpack_from("<I", data, type_off + class_idx * 4)[0]
        out.append(read_string(data, str_off, str_idx))
    return out


def dex_strings(path, query="", limit=300):
    data = open_dex(path)
    str_size, str_off = struct.unpack_from("<II", data, 0x38)
    out = []
    needle = (query or "").lower()
    for i in range(str_size):
        if len(out) >= limit:
            break
        try:
            text = read_string(data, str_off, i)
        except Exception:
            continue
        if needle and needle not in text.lower():
            continue
        out.append(text)
    return out


# ------------------------------------------------------------------- apk

def apk_list(path):
    with zipfile.ZipFile(path, "r") as z:
        return ["%10d  %s" % (info.file_size, info.filename)
                for info in z.infolist()]


def apk_extract(path, out):
    os.makedirs(out, exist_ok=True)
    with zipfile.ZipFile(path, "r") as z:
        z.extractall(out)
        return "%d files -> %s" % (len(z.namelist()), out)


# ----------------------------------------------------------------- tools

TOOL_NAMES = ["apktool", "jadx", "baksmali", "smali", "java", "keytool",
              "apksigner", "zipalign", "zip", "unzip", "adb", "python3"]


def tools_report():
    return "\n".join("%s: %s" % (name, shutil.which(name) or "not installed")
                     for name in TOOL_NAMES)


def run(command, timeout=60):
    try:
        seconds = max(1, min(int(timeout), 300))
    except Exception:
        seconds = 60
    try:
        result = subprocess.run(command, shell=True, capture_output=True,
                                text=True, timeout=seconds)
        out = (result.stdout or "") + (result.stderr or "")
        if len(out) > MAX_OUT:
            out = out[:MAX_OUT] + "\n[truncated]"
        return "exit %d\n%s" % (result.returncode, out)
    except subprocess.TimeoutExpired:
        return "timeout after %ds" % seconds
    except Exception as error:
        return "error: " + str(error)


def smali_disasm(dex, out):
    if not shutil.which("baksmali"):
        return ("baksmali not found. Try: apt-get install -y apktool "
                "(ships baksmali/smali) or pip install smali")
    os.makedirs(out, exist_ok=True)
    return run("baksmali d " + json.dumps(dex) + " -o " + json.dumps(out))


def smali_asm(directory, out):
    if not shutil.which("smali"):
        return ("smali not found. Try: apt-get install -y apktool "
                "or pip install smali")
    return run("smali a " + json.dumps(directory) + " -o " + json.dumps(out))


# ------------------------------------------------------------------- mcp

TOOLS = [
    {"name": "re_apk_list",
     "description": "List the zip entries of an APK with their sizes.",
     "inputSchema": {"type": "object", "properties": {"apk": {"type": "string"}}, "required": ["apk"]}},
    {"name": "re_apk_extract",
     "description": "Extract an APK into a directory (classes.dex, resources.arsc, lib/, ...).",
     "inputSchema": {"type": "object", "properties": {"apk": {"type": "string"}, "out": {"type": "string"}}, "required": ["apk", "out"]}},
    {"name": "re_dex_classes",
     "description": "List the class descriptors (Lcom/foo/Bar;) defined in a classes*.dex file.",
     "inputSchema": {"type": "object", "properties": {"dex": {"type": "string"}}, "required": ["dex"]}},
    {"name": "re_dex_strings",
     "description": "List strings from a classes*.dex file, optionally filtered by a query substring.",
     "inputSchema": {"type": "object", "properties": {"dex": {"type": "string"}, "query": {"type": "string"}, "limit": {"type": "integer"}}, "required": ["dex"]}},
    {"name": "re_tools",
     "description": "Report which reverse-engineering tools are installed in the guest (apktool, baksmali, smali, jadx, java, apksigner, ...).",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "re_smali_disasm",
     "description": "Disassemble a DEX to smali directories with baksmali (must be installed).",
     "inputSchema": {"type": "object", "properties": {"dex": {"type": "string"}, "out": {"type": "string"}}, "required": ["dex", "out"]}},
    {"name": "re_smali_asm",
     "description": "Assemble a smali directory back to a DEX with smali (must be installed).",
     "inputSchema": {"type": "object", "properties": {"dir": {"type": "string"}, "out": {"type": "string"}}, "required": ["dir", "out"]}},
    {"name": "re_run",
     "description": "Run a shell command in the Ubuntu guest (apktool, apksigner, zipalign, apt, pip, grep...). Max 300s.",
     "inputSchema": {"type": "object", "properties": {"command": {"type": "string"}, "timeout": {"type": "integer"}}, "required": ["command"]}},
]


def text_result(text):
    return {"content": [{"type": "text", "text": text or "Done"}], "isError": False}


def call_tool(name, args):
    try:
        if name == "re_apk_list":
            return text_result("\n".join(apk_list(args.get("apk", ""))))
        if name == "re_apk_extract":
            return text_result(apk_extract(args.get("apk", ""), args.get("out", "/tmp/apk")))
        if name == "re_dex_classes":
            classes = dex_classes(args.get("dex", ""))
            return text_result("\n".join(classes[:2000]) or "No classes")
        if name == "re_dex_strings":
            limit = int(args.get("limit", 300) or 300)
            strings = dex_strings(args.get("dex", ""), args.get("query", ""), max(1, min(limit, 5000)))
            return text_result("\n".join(strings) or "No strings")
        if name == "re_tools":
            return text_result(tools_report())
        if name == "re_smali_disasm":
            return text_result(smali_disasm(args.get("dex", ""), args.get("out", "/tmp/smali")))
        if name == "re_smali_asm":
            return text_result(smali_asm(args.get("dir", ""), args.get("out", "/tmp/classes.dex")))
        if name == "re_run":
            return text_result(run(str(args.get("command", "")), args.get("timeout", 60)))
    except Exception as error:
        return {"content": [{"type": "text", "text": "Error: " + str(error)}], "isError": True}
    return {"content": [{"type": "text", "text": "Unknown tool: " + str(name)}], "isError": True}


def send(message):
    sys.stdout.write(json.dumps(message, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def main():
    log("re mcp started")
    for raw in sys.stdin:
        raw = raw.strip()
        if not raw:
            continue
        try:
            message = json.loads(raw)
        except Exception as error:
            log("bad json " + str(error))
            continue
        method = message.get("method")
        mid = message.get("id")
        if method == "initialize":
            send({"jsonrpc": "2.0", "id": mid, "result": {
                "protocolVersion": "2024-11-05",
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "attc-re", "version": "1.0.0"}}})
        elif method == "notifications/initialized":
            pass
        elif method == "tools/list":
            send({"jsonrpc": "2.0", "id": mid, "result": {"tools": TOOLS}})
        elif method == "tools/call":
            params = message.get("params") or {}
            name = params.get("name")
            args = params.get("arguments") or {}
            try:
                result = call_tool(name, args)
            except Exception as error:
                result = {"content": [{"type": "text", "text": "Error: " + str(error)}], "isError": True}
            send({"jsonrpc": "2.0", "id": mid, "result": result})
        elif method == "ping":
            send({"jsonrpc": "2.0", "id": mid, "result": {}})
        elif mid is not None:
            send({"jsonrpc": "2.0", "id": mid, "error": {"code": -32601,
                                                                 "message": "Method not found: " + str(method)}})


if __name__ == "__main__":
    main()
