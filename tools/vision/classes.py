"""The seven answers of the clothing network, in output order, and the Open Images labels behind each."""
CLASSES = ["top", "layer", "bottom", "full", "foot", "acc", "other"]
LABELS = {
    "top": "Shirt",
    "layer": "Suit,Jacket,Coat",
    "bottom": "Trousers,Jeans,Shorts,Skirt,Miniskirt",
    "full": "Dress",
    "foot": "Footwear,Boot,High heels,Sandal",
    "acc": "Sunglasses,Hat,Belt,Tie,Scarf,Watch,Handbag,Sun hat,Backpack,Glove,Sock",
    "other": "Pillow,Towel,Book,Bottle,Box,Chair,Couch,Bed,Table,Lamp,Curtain,Plant,Houseplant,Mug,Laptop,Mobile phone,"
             "Toy,Teddy bear,Cat,Dog,Plate,Window,Door,Cupboard,Drawer",
}
GROUP_OF = {label: group for group, labels in LABELS.items() for label in labels.split(",")}
PEOPLE = {"Person", "Man", "Woman", "Girl", "Boy", "Human face", "Human body", "Human head", "Human arm", "Human leg",
          "Human hand", "Human foot", "Human hair"}


def group(path):
    return path.rsplit("/", 1)[-1].split("_")[0]


def photo(path):
    return path.rsplit("/", 1)[-1].split("_")[-2]
