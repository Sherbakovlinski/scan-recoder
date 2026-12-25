package app.radiopoisk.core;

/** Группы списка. Порядок здесь равен порядку на экране. */
public enum Group {
    DRONE("Дроны: возможные FPV"),
    CHECK("Проверить: возможные жучки"),
    VOICE("Рации и голосовая связь"),
    REMOTE("Пульты, датчики, сигнализации"),
    DATA("Цифровая передача данных"),
    AIR("Авиация"),
    BROADCAST("Радиовещание и ТВ"),
    CELL("Сотовая связь"),
    UNKNOWN("Не определено"),
    SPUR("Помехи электроники и донгла");

    public final String title;
    Group(String t) { title = t; }
}
