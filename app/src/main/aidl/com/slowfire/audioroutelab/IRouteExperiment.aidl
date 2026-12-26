package com.slowfire.audioroutelab;
interface IRouteExperiment {
    String prepare() = 0;
    String apply(String nonce) = 1;
    String restore(String journal) = 2;
    String status() = 3;
    String observe() = 4;
    boolean heartbeat(String nonce) = 5;
    void requestStop(String nonce, int reasonCode) = 6;
    void destroy() = 16777114;
}
