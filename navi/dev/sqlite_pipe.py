"""SQLite for the stand and the guide tests: one JSON request per line. The app itself uses Android's SQLite."""
import json
import sqlite3
import sys

db = sqlite3.connect(sys.argv[1], isolation_level=None)
db.execute("PRAGMA journal_mode=WAL")
for line in sys.stdin:
    kind, sql, values = json.loads(line)
    try:
        cursor = db.execute(sql, values)
        if kind == "read":
            print(json.dumps([list(row) for row in cursor]), flush=True)
        elif kind == "run":
            print("[]", flush=True)
    except sqlite3.Error as error:
        print(json.dumps({"error": str(error)}), flush=True)
