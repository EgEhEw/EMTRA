// Wide route display, 1440 x 160. Use a transparent background to keep the native map.
function render(screen, trip) {
    screen.rect(0, 0, 1440, 160, "#102032");
    screen.rect(18, 12, 98, 42, trip.color);
    screen.text(trip.route, 30, 43, 27, "#ffffff");
    screen.text(trip.destination, 136, 43, 27, "#ffffff");
    if (trip.doorsOpen) {
        screen.text("Kapılar açık", 812, 40, 21, "#7ae5c5");
        screen.text(trip.station, screen.tween(1048, 974, 500), 43, 29, "#ffffff");
    } else {
        screen.text("Sonraki durak", 790, 40, 21, "#91d7ff");
        screen.text(trip.nextStop, screen.tween(1048, 974, 500), 43, 29, "#ffffff");
    }
    screen.stops(96, 104, 1248, 17, "#f6faff");
}
