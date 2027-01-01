package ru.lastbahmut.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class BuildIdentity {
    private BuildIdentity() {}
    public static final String ID=read();
    public static final String SHORT=ID.substring(0,12);

    private static String read() {
        try(var in=BuildIdentity.class.getResourceAsStream("/lastbahmut-build.txt")) {
            if(in==null)throw new IllegalStateException("Отсутствует номер сборки Last Bahmut");
            String id=new String(in.readAllBytes(),StandardCharsets.UTF_8).trim();
            if(!id.matches("[0-9a-f]{64}"))throw new IllegalStateException("Неверный номер сборки Last Bahmut");
            return id;
        } catch(IOException ex) {throw new IllegalStateException(ex);}
    }
}
