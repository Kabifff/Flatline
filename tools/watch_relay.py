"""Forward numeric readings from an explicitly authorized phone to a Wear OS monitor."""
import argparse
import subprocess
import time

from command_center import remote


def forward(watch, data):
    args = ["adb", "-s", watch, "shell", "am", "broadcast", "--receiver-foreground",
            "-a", "app.flatline.watch.READING", "-p", "app.flatline.watch"]
    for key, value in (("level", data["level"]), ("temp", round(data["temp"] * 10)),
                       ("loop", data["loop"]), ("index", round(data.get("index", -1)))):
        args.extend(("--ei", key, str(int(value))))
    subprocess.run(args, capture_output=True, check=True, timeout=10)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phone")
    parser.add_argument("watch")
    args = parser.parse_args()
    if args.phone == args.watch:
        parser.error("Select two distinct devices")
    subprocess.run(["adb", "-s", args.watch, "shell", "am", "start", "-n",
                    "app.flatline.watch/.Monitor"], check=True, timeout=15)
    while True:
        try:
            sample = remote(args.phone, "watch")
            if isinstance(sample, dict):
                forward(args.watch, sample)
                print("Sent loop", sample["loop"])
            else:
                print(sample)
        except (KeyError, ValueError, TypeError, subprocess.SubprocessError) as error:
            print("No current reading", error)
        time.sleep(5)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
