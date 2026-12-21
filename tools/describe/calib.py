"""Builds the calibration text used to keep quality when squeezing the model to 2-3 bits.
Mixes general English text with plain caption-style sentences like the ones Seal asks for."""
import random
from datasets import load_dataset

random.seed(7)
wiki = load_dataset("Salesforce/wikitext", "wikitext-2-raw-v1", split="train")
paras = [t.strip() for t in wiki["text"] if len(t.strip()) > 300]
random.shuffle(paras)

places = ["a bedroom", "a hotel room", "a bathroom", "a living room", "a kitchen", "a beach", "a pool", "a park",
          "a car", "a studio with soft lights", "an office", "a balcony at night", "a shower", "a garden"]
people = ["a woman", "a man", "two adults", "a couple", "a group of friends", "a man and a woman", "two women", "two men"]
clothes = ["a black dress", "jeans and a white shirt", "a red bikini", "lingerie", "a towel", "casual clothes",
           "a suit", "swimwear", "a leather jacket", "nothing", "a robe", "stockings and heels"]
acts = ["sits on the bed", "kisses", "stands by the window", "dances", "takes a mirror selfie", "lies on the sofa",
        "walks toward the camera", "hugs", "poses for the camera", "laughs", "cooks", "talks on the phone",
        "relaxes in the water", "undresses", "cuddles under a blanket"]
lights = ["in warm, low light", "in bright daylight", "under neon lights", "in soft window light", "at night"]
caps = []
for _ in range(1500):
    p, c, a, pl, l = (random.choice(x) for x in (people, clothes, acts, places, lights))
    tags = ", ".join(random.sample([pl.split(" ", 1)[1], p.split(" ", 1)[1], a.split(" ")[0], l.split(" ")[-1], c.split(" ")[-1]], 4))
    caps.append(f"Title: {p.capitalize()} in {pl.split(' ', 1)[1]}\nDescription: {p.capitalize()} wearing {c} {a} in {pl} {l}.\nTags: {tags}\n")

with open("calib.txt", "w") as f:
    f.write("\n\n".join(paras[:400]))
    f.write("\n\n")
    f.write("\n".join(caps))
print("calib.txt written")
