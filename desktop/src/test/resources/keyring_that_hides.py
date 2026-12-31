"""
A keyring that, while it is locked, says it holds nothing, as KeePassXC does: GNOME's says that it
has the item and cannot give it. It takes the place of the system's on the session bus, with one item
already in it: ITEM_SERVICE ITEM_NAME SECRET. Each time it is asked to open it asks "the person",
who does not want to the first time, and does from then on. Asked for a replacement, it replaces.
"""
import sys

import dbus
import dbus.mainloop.glib
import dbus.service
from gi.repository import GLib

ROOT = "/org/freedesktop/secrets"
COLLECTION = ROOT + "/collection/test"
PROPERTIES = "org.freedesktop.DBus.Properties"
SECRETS = "org.freedesktop.Secret."


class State:
    locked = True
    asked = 0
    items = {}


class Speaker(dbus.service.Object):
    """An object with properties, all of them of one interface."""

    def properties(self):
        return {}

    @dbus.service.method(PROPERTIES, in_signature="ss", out_signature="v")
    def Get(self, interface, name):
        return self.properties()[name]

    @dbus.service.method(PROPERTIES, in_signature="s", out_signature="a{sv}")
    def GetAll(self, interface):
        return self.properties()


class Prompt(Speaker):
    @dbus.service.method(SECRETS + "Prompt", in_signature="s")
    def Prompt(self, window):
        GLib.idle_add(self.answer)

    @dbus.service.method(SECRETS + "Prompt")
    def Dismiss(self):
        self.Completed(True, dbus.Array([], signature="o"))

    def answer(self):
        State.asked += 1
        State.locked = State.asked < 2
        opened = [] if State.locked else [dbus.ObjectPath(COLLECTION)]
        self.Completed(State.locked, dbus.Array(opened, signature="o"))

    @dbus.service.signal(SECRETS + "Prompt", signature="bv")
    def Completed(self, dismissed, result):
        pass


class Item(Speaker):
    def __init__(self, bus, path, attributes, value):
        super().__init__(bus, path)
        self.path, self.attributes, self.value = path, attributes, value

    def properties(self):
        return {
            "Locked": State.locked, "Label": "Item", "Attributes": dbus.Dictionary(self.attributes, signature="ss"),
            "Created": dbus.UInt64(1), "Modified": dbus.UInt64(1),
        }

    def secret(self, session):
        return dbus.Struct((session, dbus.ByteArray(b""), dbus.ByteArray(self.value), "text/plain"), signature="oayays")


class Collection(Speaker):
    def properties(self):
        there = [] if State.locked else [dbus.ObjectPath(path) for path in State.items]
        return {
            "Locked": State.locked, "Label": "Test", "Items": dbus.Array(there, signature="o"),
            "Created": dbus.UInt64(1), "Modified": dbus.UInt64(1),
        }

    @dbus.service.method(SECRETS + "Collection", in_signature="a{sv}(oayays)b", out_signature="oo")
    def CreateItem(self, properties, secret, replace):
        if State.locked:
            raise dbus.DBusException("It is locked", name=SECRETS + "Error.IsLocked")
        attributes = {str(k): str(v) for k, v in properties[SECRETS + "Item.Attributes"].items()}
        same = [item for item in State.items.values() if item.attributes == attributes]
        if replace and same:
            same[0].value = bytes(secret[2])
            return same[0].path, "/"
        path = COLLECTION + "/%d" % (len(State.items) + 1)
        State.items[path] = Item(self.connection, path, attributes, bytes(secret[2]))
        return path, "/"


class Service(Speaker):
    def properties(self):
        return {"Collections": dbus.Array([dbus.ObjectPath(COLLECTION)], signature="o")}

    @dbus.service.method(SECRETS + "Service", in_signature="sv", out_signature="vo")
    def OpenSession(self, algorithm, value):
        if algorithm != "plain":
            raise dbus.DBusException("Only plain", name="org.freedesktop.DBus.Error.NotSupported")
        return "", ROOT + "/session/1"

    @dbus.service.method(SECRETS + "Service", in_signature="a{ss}", out_signature="aoao")
    def SearchItems(self, attributes):
        found = [path for path, item in State.items.items() if attributes.items() <= item.attributes.items()]
        return [] if State.locked else found, []

    @dbus.service.method(SECRETS + "Service", in_signature="ao", out_signature="aoo")
    def Unlock(self, objects):
        return ([], ROOT + "/prompt/1") if State.locked else (objects, "/")

    @dbus.service.method(SECRETS + "Service", in_signature="aoo", out_signature="a{o(oayays)}")
    def GetSecrets(self, items, session):
        return {} if State.locked else {path: State.items[path].secret(session) for path in items}

    @dbus.service.method(SECRETS + "Service", in_signature="s", out_signature="o")
    def ReadAlias(self, name):
        return COLLECTION if name == "default" else "/"


dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
bus = dbus.SessionBus()
service, name, secret = sys.argv[1:]
first = COLLECTION + "/1"
schema = "es.albertohernandez.inaki.desktop"
State.items[first] = Item(bus, first, {"service": service, "name": name, "xdg:schema": schema}, secret.encode())
spoken = [
    Service(bus, ROOT), Prompt(bus, ROOT + "/prompt/1"),
    # The one collection, by its name and as the default one.
    Collection(bus, COLLECTION), Collection(bus, ROOT + "/aliases/default"),
]
owner = dbus.service.BusName("org.freedesktop.secrets", bus, do_not_queue=True)
print("ready", flush=True)
GLib.MainLoop().run()
