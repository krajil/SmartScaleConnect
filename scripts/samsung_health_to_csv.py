"""Convert a Samsung Health weight export (com.samsung.health.weight.*.csv)
into the SmartScaleConnect CSV format.

Usage: python3 samsung_health_to_csv.py <samsung weight csv> <output csv> [timezone]

Samsung stores times in UTC; they are written as local wall time in the given
IANA timezone (default: Europe/Berlin), which must match the machine that runs
scaleconnect, because its CSV reader uses local time."""
import csv, sys
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

src, dst = sys.argv[1], sys.argv[2]
tz = ZoneInfo(sys.argv[3] if len(sys.argv) > 3 else "Europe/Berlin")
rows = list(csv.reader(open(src, encoding="utf-8-sig")))
head = rows[1]
recs = [dict(zip(head, r)) for r in rows[2:] if r and len(r) >= len(head) - 1]

def f(x):
    try: return float(x)
    except ValueError: return 0.0

out = []
for r in recs:
    w = f(r["weight"])
    if not (20 <= w <= 300): continue
    t = datetime.strptime(r["start_time"][:19], "%Y-%m-%d %H:%M:%S").replace(tzinfo=timezone.utc)
    h = f(r["height"])
    fat = f(r["body_fat"])
    water = f(r["total_body_water"])
    smm = f(r["skeletal_muscle_mass"])
    muscle = 0.0
    if smm > 0.55 * w:  # some sources store total muscle mass in this field
        muscle, smm = smm, 0.0
    out.append(dict(
        t=t, Weight=round(w, 2),
        BMI=round(w / (h / 100) ** 2, 1) if h > 0 else "",
        BodyFat=round(fat, 1) if fat else "",
        BodyWater=round(water / w * 100, 1) if water else "",
        MuscleMass=round(muscle, 2) if muscle else "",
        BasalMetabolism=int(f(r["basal_metabolic_rate"])) or "",
        SkeletalMuscleMass=round(smm, 2) if smm else "",
        Source={"com.fitbit.FitbitMobile": "Samsung Health (Fitbit)", "com.google.android.apps.fitness": "Samsung Health (Google Fit)"}.get(r["pkg_name"], "Samsung Health"),
        full=bool(fat),
    ))

# drop near-duplicates inside the export (same weighing via Fitbit/Google Fit etc.)
out.sort(key=lambda x: x["t"])
keep = []
for x in out:
    if keep and (x["t"] - keep[-1]["t"]).total_seconds() < 1800:
        if x["full"] and not keep[-1]["full"]:
            keep[-1] = x
        continue
    keep.append(x)

cols = ["Date","Weight","BMI","BodyFat","BodyWater","BoneMass","MetabolicAge","MuscleMass",
        "PhysiqueRating","ProteinMass","VisceralFat","BasalMetabolism","HeartRate",
        "SkeletalMuscleMass","User","Source"]
with open(dst, "w", newline="") as fh:
    wr = csv.writer(fh, lineterminator="\n")
    wr.writerow(cols)
    for x in keep:
        x["Date"] = x["t"].astimezone(tz).strftime("%Y-%m-%d %H:%M:%S")
        wr.writerow([x.get(c, "") for c in cols])
print(f"{len(recs)} rows read, {len(out)} valid, {len(keep)} written; "
      f"{keep[0]['Date']} .. {keep[-1]['Date']}", file=sys.stderr)
