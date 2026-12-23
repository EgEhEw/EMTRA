// Full-screen route display. The animation restarts on a stop or door change.
function render(screen, trip) {
    screen.rect(0, 0, 640, 360, "#0d2138");
    screen.rect(0, 0, 640, 8, trip.color);
    screen.rect(28, 30, 88, 46, trip.color);
    screen.text(trip.route, 42, 63, 28, "#ffffff");
    screen.text(trip.destination, 138, 62, 26, "#ffffff");
    if (trip.doorsOpen) {
        screen.text("Bulunduğunuz durak", 32, 146, 23, "#7ce9b0");
        screen.text(trip.station, screen.tween(118, 30, 550), 214, 50, "#ffffff");
        screen.text("Kapılar açık", 32, 318, 21, "#7ce9b0");
    } else {
        screen.text("Sonraki durak", 32, 146, 23, "#92d7ff");
        screen.text(trip.nextStop, screen.tween(118, 30, 550), 214, 50, "#ffffff");
        screen.text("Ardından", 32, 318, 21, "#92d7ff");
        screen.text(trip.followingStop, 160, 318, 21, "#ffffff");
    }
    screen.rect(32, 261, 576, 3, "#405571");
    screen.rect(32, 261, screen.tween(0, 576, 950), 3, trip.color);
}
