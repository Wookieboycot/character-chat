"""For the phone test: changes and checks a copy of the test phone's chats."""
import json
import sqlite3
import sys

db = sqlite3.connect(sys.argv[1])
if sys.argv[2] == "check":
    rows = db.execute("SELECT text, told FROM notice").fetchall()
    if any("482913" in t for t, _ in rows):
        sys.exit("A sign-in code was saved")
    first = db.execute("SELECT COUNT(*) FROM message WHERE first = 1").fetchone()[0]
    sys.exit(0 if first == 1 and [(t, told > 0) for t, told in rows] == [("want to get tacos later", True)] else 1)
elif sys.argv[2] == "show":
    print(db.execute("SELECT * FROM notice").fetchall(), db.execute("SELECT id, person, from_me, first, time FROM message ORDER BY id DESC LIMIT 5").fetchall())
else:
    more = json.loads(db.execute("SELECT more FROM person WHERE id = 1").fetchone()[0])
    more["aware"] = f"weather;{sys.argv[2]}:ALL:1"
    db.execute("UPDATE person SET more = ? WHERE id = 1", (json.dumps(more),))
    db.commit()
    db.execute("PRAGMA journal_mode = DELETE")
