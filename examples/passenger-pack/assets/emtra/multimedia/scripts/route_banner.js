// Transparent lower third. The GIF playlist stays visible behind this script.
function render(screen, trip) {
    screen.rect(0, screen.tween(360, 264, 450), 640, 96, "#ed102436");
    screen.rect(0, screen.tween(360, 264, 450), 8, 96, trip.color);
    if (trip.doorsOpen) {
        screen.text("Kapılar açık", 24, screen.tween(406, 298, 450), 19, "#91ebbd");
        screen.text(trip.station, 24, screen.tween(447, 339, 450), 32, "#ffffff");
    } else {
        screen.text("Sonraki durak", 24, screen.tween(406, 298, 450), 19, "#a3d8ff");
        screen.text(trip.nextStop, 24, screen.tween(447, 339, 450), 32, "#ffffff");
    }
}
