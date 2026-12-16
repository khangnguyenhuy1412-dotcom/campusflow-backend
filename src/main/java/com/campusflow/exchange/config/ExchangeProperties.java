package com.campusflow.exchange.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Hand-over settings.
 *
 * @param confirmWindow           how long the receiver has to confirm (or object) after the giver marked
 *                                a meetup deal as delivered; afterwards the deal completes by itself
 * @param shippingConfirmWindow   the same for a shipped item, counted from shipping (parcels take days)
 * @param shipWindow              how long a shipping seller has to send the item after the buyer paid;
 *                                afterwards the deal is cancelled and the buyer refunded
 * @param payWindow               how long the buyer has to pay a deal that must be prepaid (shipping, or
 *                                a "prepaid only" listing); afterwards the deal is cancelled
 * @param staleAfter              an accepted meetup deal nobody moved forward this long is reminded
 * @param staleGrace              and cancelled this long after the reminder
 * @param returnConfirmWindow     how long the giver has to confirm a returned item (or dispute it) after
 *                                the receiver sent it back; afterwards the receiver is refunded
 * @param autoCompleteCheckEvery how often overdue deals are looked for
 */
@ConfigurationProperties(prefix = "app.exchanges")
public record ExchangeProperties(Duration confirmWindow, Duration shippingConfirmWindow, Duration shipWindow,
        Duration payWindow, Duration staleAfter, Duration staleGrace, Duration returnConfirmWindow,
        Duration autoCompleteCheckEvery) {

    public Duration confirmWindowFor(boolean shipping) {
        return shipping ? shippingConfirmWindow : confirmWindow;
    }
}
