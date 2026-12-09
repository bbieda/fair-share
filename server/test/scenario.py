"""Two people sharing a group through server/api/api.php, end to end, on an empty database.

How to run it locally with Docker: docs/chmura.md, section "Test serwera".
Usage: python scenario.py http://localhost:8089/fairshare/api.php
"""
import json
import sys
import urllib.error
import urllib.request
import uuid

URL = sys.argv[1]
failures = []


def call(action, body=None, token=None, method="POST"):
    data = None if method == "GET" else json.dumps(body or {}).encode()
    req = urllib.request.Request(f"{URL}?action={action}", data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("X-FairShare-Token", token)
    try:
        with urllib.request.urlopen(req) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        text = e.read()
        try:
            return e.code, json.loads(text)
        except ValueError:
            return e.code, {"raw": text.decode(errors="replace")}


def check(name, cond, detail=""):
    print(("PASS " if cond else "FAIL ") + name + ("" if cond else f"  -> {detail}"))
    if not cond:
        failures.append(name)


def uid():
    return str(uuid.uuid4())


op_counter = [0]


def op(type_, data):
    op_counter[0] += 1
    return {"op_id": op_counter[0], "type": type_, "data": data}


s, r = call("ping", method="GET")
check("ping", s == 200 and r.get("tables") == 14, r)
check("ping does not reveal versions", "php" not in r, r)

s, a = call("register", {"email": "Ala@Example.com", "password": "haslo1234", "name": "Ala"})
check("register A", s == 200 and a["ok"] and a["email"] == "ala@example.com", a)
s, b = call("register", {"email": "kasia@example.com", "password": "haslo1234", "name": "Kasia K"})
check("register B", s == 200, b)
s, r = call("register", {"email": "ala@example.com", "password": "haslo1234", "name": "X"})
check("duplicate email -> 409", s == 409, (s, r))
s, r = call("register", {"email": "x@example.com", "password": "short", "name": "X"})
check("short password -> 400", s == 400, (s, r))
s, r = call("login", {"email": "ala@example.com", "password": "wrong-pass"})
check("wrong password -> 401", s == 401, (s, r))
s, r = call("login", {"email": "ALA@example.com ", "password": "haslo1234"})
check("login A (case/space-insensitive email)", s == 200 and r["person"]["id"] == a["person"]["id"], r)
s, r = call("pull", {"since": 0}, token="0" * 64)
check("bad token -> 401", s == 401, (s, r))

A, B = a["token"], b["token"]
me_a, me_b = a["person"]["id"], b["person"]["id"]

# Device B2: Kasia logged in on a second phone before joining anything
s, b2pull = call("pull", {"since": 0}, B)
check("B2 initial pull: only herself", s == 200 and len(b2pull["persons"]) == 1 and not b2pull["groups"], b2pull)
b2_cursor = b2pull["cursor"]

g, k, e1, e2, e3 = uid(), uid(), uid(), uid(), uid()
ops_a = [
    op("create_group", {"id": g, "name": "Mieszkanie", "invite_code": "ABCD2345", "created_at": 1}),
    op("add_person", {"group_id": g, "person_id": k, "name": "Kasia"}),
    op("add_expense", {
        "id": e1, "group_id": g, "payer_id": me_a, "amount": 10000, "description": "Zakupy", "category": "GROCERIES",
        "day": 20000, "is_settlement": False, "created_at": 2,
        "shares": [{"person_id": me_a, "amount": 5000}, {"person_id": k, "amount": 5000}],
        "items": [
            {"name": "Mleko", "price": 4000, "position": 0, "shares": [{"person_id": me_a, "amount": 2000}, {"person_id": k, "amount": 2000}]},
            {"name": "Ser", "price": 6000, "position": 1, "shares": [{"person_id": me_a, "amount": 3000}, {"person_id": k, "amount": 3000}]},
        ],
    }),
    op("add_activity", {"id": uid(), "group_id": g, "type": "ADD_EXPENSE", "description": "Dodano wydatek",
                        "involves": [me_a, k], "created_at": 3}),
]
s, r = call("push", {"ops": ops_a}, A)
check("A push group+placeholder+expense", s == 200 and all(x["ok"] for x in r["results"]), r)
s, r = call("push", {"ops": ops_a}, A)
check("A push again is idempotent", s == 200 and all(x["ok"] for x in r["results"]), r)

s, pa = call("pull", {"since": 0}, A)
check("A full pull", s == 200 and len(pa["groups"]) == 1 and len(pa["expenses"]) == 1 and len(pa["members"]) == 2, pa)
check("invite code kept", pa["groups"][0]["invite_code"] == "ABCD2345", pa["groups"])
check("expense has items", len(pa["expenses"][0]["items"]) == 2, pa["expenses"])
check("activity once", len(pa["activity"]) == 1, pa["activity"])
a_cursor = pa["cursor"]

s, r = call("pull", {"since": a_cursor}, A)
check("A pull with nothing new", s == 200 and not r["full"] and not r["expenses"] and not r["groups"], r)

# Kasia's rules: she is not in the group yet
s, r = call("push", {"ops": [op("add_expense", {
    "id": uid(), "group_id": g, "payer_id": me_b, "amount": 100, "description": "x", "category": None, "day": 1,
    "is_settlement": False, "created_at": 1, "shares": [{"person_id": me_b, "amount": 100}], "items": []})]}, B)
check("non-member expense rejected", s == 200 and r["results"][0]["ok"] is False, r)

s, r = call("join_preview", {"code": "abcd-2345"}, B)
check("join preview with dash/lowercase", s == 200 and r["placeholders"] == [{"id": k, "name": "Kasia"}] and not r["already_member"], r)
s, r = call("join_preview", {"code": "ZZZZ9999"}, B)
check("unknown code -> 404", s == 404, (s, r))
s, r = call("join", {"code": "ABCD2345", "claim_person_id": k}, B)
check("B joins as placeholder Kasia", s == 200 and r["group_id"] == g, r)
s, r = call("join", {"code": "ABCD2345", "claim_person_id": k}, B)
check("join again is harmless", s == 200, r)

s, pa2 = call("pull", {"since": a_cursor}, A)
exp = pa2["expenses"][0] if pa2["expenses"] else {}
check("A sees shares moved to B", sorted(x["person_id"] for x in exp.get("shares", [])) == sorted([me_a, me_b]), pa2)
check("A sees item shares moved to B", all(
    sorted(x["person_id"] for x in it["shares"]) == sorted([me_a, me_b]) for it in exp.get("items", [])), exp)
mem = {(m["person_id"], m["deleted"]) for m in pa2["members"]}
check("A sees placeholder left, B joined", (k, True) in mem and (me_b, False) in mem, pa2["members"])
check("A gets B's person row", any(p["id"] == me_b and p["has_account"] for p in pa2["persons"]), pa2["persons"])
check("A gets join activity", any(x["type"] == "JOIN_GROUP" for x in pa2["activity"]), pa2["activity"])
a_cursor = pa2["cursor"]

s, pb = call("pull", {"since": 0}, B)
check("B full pull sees group and expense", len(pb["groups"]) == 1 and len(pb["expenses"]) == 1, pb)
b_cursor = pb["cursor"]

s, r = call("pull", {"since": b2_cursor}, B)
check("B2 (old cursor, joined on another phone) gets a full pull", r.get("full") is True and len(r["groups"]) == 1, r)

# Ala was offline: she still uses the placeholder id; the server maps it to Kasia's account
s, r = call("push", {"ops": [op("add_expense", {
    "id": e2, "group_id": g, "payer_id": k, "amount": 3001, "description": "Pizza", "category": "FOOD", "day": 20001,
    "is_settlement": False, "created_at": 5,
    "shares": [{"person_id": me_a, "amount": 1500}, {"person_id": k, "amount": 1501}], "items": []})]}, A)
check("offline expense naming the placeholder accepted", r["results"][0]["ok"] is True, r)

bad = [
    ("shares do not sum", {"amount": 100, "shares": [{"person_id": me_a, "amount": 99}]}),
    ("zero share", {"amount": 100, "shares": [{"person_id": me_a, "amount": 100}, {"person_id": me_b, "amount": 0}]}),
    ("stranger in shares", {"amount": 100, "shares": [{"person_id": uid(), "amount": 100}]}),
    ("items do not match shares", {"amount": 100, "shares": [{"person_id": me_a, "amount": 100}],
                                   "items": [{"name": "a", "price": 100, "position": 0, "shares": [{"person_id": me_b, "amount": 100}]}]}),
]
for name, patch in bad:
    data = {"id": uid(), "group_id": g, "payer_id": me_a, "description": "x", "category": None, "day": 1,
            "is_settlement": False, "created_at": 1, "items": []}
    data.update(patch)
    s, r = call("push", {"ops": [op("add_expense", data)]}, A)
    check("rejected: " + name, r["results"][0]["ok"] is False, r)

s, r = call("push", {"ops": [op("delete_expense", {"id": e1}), op("delete_expense", {"id": e1})]}, B)
check("B deletes expense (twice, idempotent)", all(x["ok"] for x in r["results"]), r)
s, r = call("push", {"ops": [op("add_expense", {
    "id": e1, "group_id": g, "payer_id": me_a, "amount": 1, "description": "x", "category": None, "day": 1,
    "is_settlement": False, "created_at": 1, "shares": [{"person_id": me_a, "amount": 1}], "items": []})]}, A)
check("re-sent add of a deleted expense does not revive it", r["results"][0]["ok"] is True, r)

s, pa3 = call("pull", {"since": a_cursor}, A)
by_id = {x["id"]: x for x in pa3["expenses"]}
check("A sees tombstone for deleted expense", by_id.get(e1, {}).get("deleted") is True, pa3["expenses"])
check("A sees pizza with Kasia's account", sorted(x["person_id"] for x in by_id.get(e2, {}).get("shares", [])) == sorted([me_a, me_b])
      and by_id[e2]["payer_id"] == me_b, by_id.get(e2))

s, r = call("push", {"ops": [
    op("update_profile", {"name": "Kasia Kowalska", "payment_details": "BLIK 500", "default_currency": "PLN"}),
    op("update_group", {"id": g, "name": "Mieszkanie 2", "archived": False}),
    op("update_person", {"person_id": me_a, "payment_details": "hack"}),
    op("unknown_op", {}),
]}, B)
res = [x["ok"] for x in r["results"]]
check("profile+rename ok, editing an account's details and unknown op rejected", res == [True, True, False, False], r)

s, pa4 = call("pull", {"since": pa3["cursor"]}, A)
check("A sees B's new name and group rename",
      any(p["name"] == "Kasia Kowalska" and p["payment_details"] == "BLIK 500" for p in pa4["persons"])
      and pa4["groups"] and pa4["groups"][0]["name"] == "Mieszkanie 2", pa4)

# Personal entries stay private
s, r = call("push", {"ops": [op("add_activity", {"id": uid(), "group_id": None, "type": "PROFILE_UPDATE",
                                                  "description": "secret", "involves": [], "created_at": 9})]}, B)
s, pa5 = call("pull", {"since": 0}, A)
check("B's personal activity not visible to A", all(x["description"] != "secret" for x in pa5["activity"]), pa5["activity"])

# Removing people. Kasia's pizza left her 15.00 on the plus side: she cannot be removed until that is settled
def remove(person, token, description="x nie należy już do grupy"):
    return call("push", {"ops": [op("remove_member", {"group_id": g, "person_id": person, "activity_id": uid(),
                                                      "description": description, "created_at": 10})]}, token)


s, r = remove(me_b, A)
check("removing someone with a balance rejected", r["results"][0]["ok"] is False, r)
p = uid()
call("push", {"ops": [op("add_person", {"group_id": g, "person_id": p, "name": "Piotr"})]}, A)
s, r = remove(p, A, "Piotr nie należy już do grupy")
check("removing a person added by mistake", r["results"][0]["ok"] is True, r)
s, r = remove(p, A)
check("removing again is harmless", r["results"][0]["ok"] is True, r)
s, pa6 = call("pull", {"since": pa5["cursor"]}, A)
check("A sees Piotr removed", any(m["person_id"] == p and m["deleted"] for m in pa6["members"]), pa6["members"])
check("removal in the activity once", [x["type"] for x in pa6["activity"]].count("REMOVE_MEMBER") == 1, pa6["activity"])
s, r = call("push", {"ops": [op("add_expense", {
    "id": uid(), "group_id": g, "payer_id": me_a, "amount": 200, "description": "x", "category": None, "day": 1,
    "is_settlement": False, "created_at": 1, "shares": [{"person_id": me_a, "amount": 100}, {"person_id": p, "amount": 100}],
    "items": []})]}, A)
check("expense with a removed person rejected", r["results"][0]["ok"] is False, r)

# A repayment Kasia has to confirm: it does not count until she does, and her "no" takes it away
def repay(expense, awaiting):
    return call("push", {"ops": [op("add_expense", {
        "id": expense, "group_id": g, "payer_id": me_a, "amount": 1500, "description": "Spłata dla Kasi",
        "category": None, "day": 20002, "is_settlement": True, "awaiting_id": awaiting, "created_at": 11,
        "shares": [{"person_id": me_b, "amount": 1500}], "items": []})]}, A)


def answer(type_, expense, token):
    return call("push", {"ops": [op(type_, {"id": expense, "activity_id": uid(), "description": "x",
                                            "created_at": 12})]}, token)


s, pb_before = call("pull", {"since": 0}, B)
pend = uid()
s, r = repay(pend, me_b)
check("A records a repayment for Kasia to confirm", r["results"][0]["ok"] is True, r)
s, r = remove(me_b, A)
check("an unconfirmed repayment does not settle the balance", r["results"][0]["ok"] is False, r)
s, r = call("pull", {"since": 0}, B)
check("Kasia sees it waiting for her", [x.get("awaiting_id") for x in r["expenses"] if x["id"] == pend] == [me_b], r["expenses"])
s, r = answer("confirm_settlement", pend, A)
check("only Kasia can confirm it", r["results"][0]["ok"] is False, r)
s, r = answer("reject_settlement", pend, B)
check("Kasia rejects it", r["results"][0]["ok"] is True, r)
s, r = answer("reject_settlement", pend, B)
check("rejecting again is harmless", r["results"][0]["ok"] is True, r)
s, r = answer("confirm_settlement", pend, B)
check("a rejected repayment cannot be confirmed", r["results"][0]["ok"] is False, r)
s, r = call("pull", {"since": 0}, A)
check("A sees it gone, and Kasia's answer", any(x["id"] == pend and x["deleted"] for x in r["expenses"])
      and [x["type"] for x in r["activity"]].count("SETTLEMENT_REJECTED") == 1, r)
pend2 = uid()
s, r = repay(pend2, me_b)
s, r = answer("confirm_settlement", pend2, B)
check("Kasia confirms the next one", r["results"][0]["ok"] is True, r)
s, r = answer("confirm_settlement", pend2, B)
check("confirming again is harmless", r["results"][0]["ok"] is True, r)
s, r = answer("reject_settlement", pend2, B)
check("a confirmed repayment cannot be rejected", r["results"][0]["ok"] is False, r)
s, r = call("pull", {"since": 0}, A)
check("A sees it confirmed", [x.get("awaiting_id", "?") for x in r["expenses"] if x["id"] == pend2] == [None], r["expenses"])
s, r = remove(me_b, A, "Kasia nie należy już do grupy")
check("removing Kasia once settled", r["results"][0]["ok"] is True, r)
s, r = call("pull", {"since": pb_before["cursor"]}, B)
check("removed Kasia gets a full pull without the group", r.get("full") is True and not r["groups"] and not r["expenses"], r)
s, r = call("push", {"ops": [op("add_expense", {
    "id": uid(), "group_id": g, "payer_id": me_b, "amount": 100, "description": "x", "category": None, "day": 1,
    "is_settlement": False, "created_at": 1, "shares": [{"person_id": me_b, "amount": 100}], "items": []})]}, B)
check("removed person cannot add expenses", r["results"][0]["ok"] is False, r)
s, r = call("pull", {"since": 0}, A)
check("a new phone of A still knows Kasia (her past expenses)", any(x["id"] == me_b for x in r["persons"]), r["persons"])

s, r = call("join", {"code": "ABCD2345"}, B)
check("Kasia can come back with the code", s == 200 and r["group_id"] == g, r)
s, r = remove(me_b, B, "Opuszczenie grupy „Mieszkanie 2”")
check("Kasia leaves by herself", r["results"][0]["ok"] is True, r)
s, r = remove(me_b, B)
check("leaving sent again is harmless", r["results"][0]["ok"] is True, r)
s, r = call("pull", {"since": pa6["cursor"]}, A)
check("A sees Kasia leave", any(x["type"] == "LEAVE_GROUP" for x in r["activity"])
      and any(m["person_id"] == me_b and m["deleted"] for m in r["members"]), r)
s, r = call("join", {"code": "ABCD2345"}, B)
check("and join again", s == 200, r)

# Renaming someone without an account; people with one name themselves
t = uid()
call("push", {"ops": [op("add_person", {"group_id": g, "person_id": t, "name": "Tomek"})]}, A)
s, r = call("push", {"ops": [op("update_person", {"person_id": t, "name": "Tomasz"}),
                             op("update_person", {"person_id": me_b, "name": "Hacked"})]}, A)
check("rename a person without an account, not an account", [x["ok"] for x in r["results"]] == [True, False], r)
s, r = call("pull", {"since": 0}, A)
tomasz = [p_ for p_ in r["persons"] if p_["id"] == t]
check("everyone gets the new name, payment details untouched", tomasz and tomasz[0]["name"] == "Tomasz", tomasz)

# Someone without an account cannot confirm anything: their repayment counts right away
tx = uid()
s, r = call("push", {"ops": [op("add_expense", {
    "id": tx, "group_id": g, "payer_id": t, "amount": 300, "description": "Spłata od Tomka", "category": None,
    "day": 20002, "is_settlement": True, "awaiting_id": t, "created_at": 11,
    "shares": [{"person_id": me_a, "amount": 300}], "items": []})]}, A)
s, r = call("pull", {"since": 0}, A)
check("repayment of a person without an account counts at once",
      [x.get("awaiting_id", "?") for x in r["expenses"] if x["id"] == tx] == [None], r["expenses"])

# Profile photos: on the server, visible to the people sharing a group
JPEG = "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAYEBQYFBAYGBQYHBwYIChAKCgkJChQODwwQFxQYGBcUFhYaHSUfGhsjHBYWICwgIyYnKSopGR8tMC0oMCUoKSj/2wBDAQcHBwoIChMKChMoGhYaKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCj/wAARCAAQABADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDIooor5E/SD//Z"
photo1 = uid()
s, r = call("push", {"ops": [op("set_photo", {"photo_id": photo1, "data": JPEG})]}, A)
check("A sets a profile photo", r["results"][0]["ok"] is True, r)
s, r = call("push", {"ops": [op("set_photo", {"photo_id": uid(), "data": "aGVsbG8gd29ybGQ=" * 20})]}, A)
check("not a JPEG -> rejected", r["results"][0]["ok"] is False, r)
s, r = call("push", {"ops": [op("set_photo", {"photo_id": uid(), "data": "A" * 500000})]}, A)
check("too big -> rejected", r["results"][0]["ok"] is False, r)
s, r = call("pull", {"since": 0}, B)
check("Kasia sees A's photo id", [p_["photo_id"] for p_ in r["persons"] if p_["id"] == me_a] == [photo1], r["persons"])
s, r = call("photo", {"person_id": me_a}, B)
check("Kasia downloads A's photo", s == 200 and r["photo_id"] == photo1 and r["data"] == JPEG, (s, str(r)[:200]))
s, r = call("photo", {"person_id": uid()}, B)
check("a stranger's photo -> 404", s == 404, (s, r))
s, r = call("photo", {"person_id": me_a})
check("photo needs login", s == 401, (s, r))
s, r = call("push", {"ops": [op("set_photo", {"photo_id": None})]}, A)
s, r2 = call("photo", {"person_id": me_a}, B)
s3, r3 = call("pull", {"since": 0}, B)
check("A removes the photo", r["results"][0]["ok"] is True and s == 404
      and [p_["photo_id"] for p_ in r3["persons"] if p_["id"] == me_a] == [None], (r, s, r3["persons"]))
call("push", {"ops": [op("set_photo", {"photo_id": uid(), "data": JPEG})]}, B)

# Changing the password: other phones are logged out, this one stays
s, a2 = call("login", {"email": "ala@example.com", "password": "haslo1234"})
s, r = call("change_password", {"password": "wrong-pass", "new_password": "nowehaslo1"}, A)
check("change password: wrong current password -> 403", s == 403, (s, r))
s, r = call("change_password", {"password": "haslo1234", "new_password": "krotkie"}, A)
check("change password: new one too short -> 400", s == 400, (s, r))
s, r = call("change_password", {"password": "haslo1234", "new_password": "nowehaslo1"}, A)
check("change password", s == 200, (s, r))
s, r = call("pull", {"since": 0}, A)
check("this phone stays logged in", s == 200, s)
s, r = call("pull", {"since": 0}, a2["token"])
check("the other phone is logged out", s == 401, s)
s, r = call("login", {"email": "ala@example.com", "password": "haslo1234"})
check("old password no longer works", s == 401, (s, r))
s, r = call("login", {"email": "ala@example.com", "password": "nowehaslo1"})
check("new password works", s == 200, (s, r))

# Deleting Kasia's account: she stays in the group as a person without an account
s, r = call("delete_account", {"password": "wrong-pass"}, B)
check("delete account: wrong password -> 403", s == 403, (s, r))
s, before = call("pull", {"since": 0}, A)
s, r = call("delete_account", {"password": "haslo1234"}, B)
check("delete account", s == 200, (s, r))
s, r = call("pull", {"since": 0}, B)
check("deleted account's token is dead", s == 401, s)
s, r = call("login", {"email": "kasia@example.com", "password": "haslo1234"})
check("deleted account cannot log in", s == 401, (s, r))
s, r = call("pull", {"since": before["cursor"]}, A)
kasia = [p_ for p_ in r["persons"] if p_["id"] == me_b]
check("the others see her without an account and without payment details",
      kasia and kasia[0]["has_account"] is False and kasia[0]["payment_details"] is None, kasia)
s, r = call("photo", {"person_id": me_b}, A)
check("and without her photo", s == 404 and kasia and kasia[0]["photo_id"] is None, (s, kasia))
s, r = remove(me_b, A, "Kasia nie należy już do grupy")
check("and can remove her (balance 0)", r["results"][0]["ok"] is True, r)

# Receipt items keep the product category given by the item-name model
ec = uid()
s, r = call("push", {"ops": [op("add_expense", {
    "id": ec, "group_id": g, "payer_id": me_a, "amount": 700, "description": "Biedronka", "category": "GROCERIES",
    "day": 20003, "is_settlement": False, "created_at": 12, "shares": [{"person_id": me_a, "amount": 700}],
    "items": [
        {"name": "Mleko 2%", "price": 400, "position": 0, "category": "NABIAL", "shares": [{"person_id": me_a, "amount": 400}]},
        {"name": "Bułka", "price": 300, "position": 1, "shares": [{"person_id": me_a, "amount": 300}]},
    ]})]}, A)
check("expense with item categories", r["results"][0]["ok"] is True, r)
s, r = call("pull", {"since": 0}, A)
items = next((x["items"] for x in r["expenses"] if x["id"] == ec), [])
check("item categories come back (none = null)", [i.get("category") for i in items] == ["NABIAL", None], items)

# The AI proxy: each purpose has its own models
s, r = call("gemini", {"purpose": "poems", "model": "gemma-4-26b-a4b-it", "request_json": "{}"}, A)
check("gemini: unknown purpose -> 400", s == 400, (s, r))
s, r = call("gemini", {"purpose": "polish", "model": "gemini-4-hydrogen", "request_json": "{}"}, A)
check("gemini: a summary model is not for item names -> 400", s == 400, (s, r))
s, r = call("gemini", {"purpose": "insights", "model": "gemini-4-hydrogen", "request_json": "{}"}, A)
check("gemini: summary model passes the checks (AI off here -> 503)", s == 503, (s, r))

s, r = call("gemini", {"model": "gemini-3.5-flash-lite", "request_json": "{}"})
check("gemini needs login", s == 401, (s, r))
s, r = call("gemini", {"model": "some-other-model", "request_json": "{}"}, A)
check("gemini: unknown model refused (or AI off)", s in (400, 503), (s, r))

s, r = call("logout", {}, B)
s, r = call("pull", {"since": 0}, B)
check("token dead after logout", s == 401, (s, r))

# Guessing a password: after 10 wrong tries in 15 minutes even the right one is refused for a while
call("register", {"email": "lock@example.com", "password": "haslo1234", "name": "Lock"})
for _ in range(10):
    call("login", {"email": "lock@example.com", "password": "wrong-pass"})
s, r = call("login", {"email": "lock@example.com", "password": "haslo1234"})
check("login locked after 10 wrong passwords", s == 429, (s, r))

# New accounts: at most 5 per hour from one address (A, B and lock@ are already 3)
codes = [call("register", {"email": f"spam{i}@example.com", "password": "haslo1234", "name": "S"})[0] for i in range(4)]
check("6th new account from one address refused", codes[:2] == [200, 200] and codes[2:] == [429, 429], codes)

print()
print("ALL PASSED" if not failures else f"{len(failures)} FAILED: {failures}")
sys.exit(1 if failures else 0)
