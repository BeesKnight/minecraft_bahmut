package ru.lastbahmut.client.interactions;

import java.util.UUID;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.network.Link;

/** Match a receipt to this gesture, independently of other messages arriving in the meantime. */
public record FieldRequest(String campaign,long revision,UUID id) {
    public static FieldRequest send(String campaign,long revision,String command) {
        return new FieldRequest(campaign,revision,Link.request(revision,command));
    }

    public boolean accepts(Reply reply) {
        return id.equals(reply.requestId()) && campaign.equals(reply.campaignId()) && reply.revision()>=revision;
    }
}
