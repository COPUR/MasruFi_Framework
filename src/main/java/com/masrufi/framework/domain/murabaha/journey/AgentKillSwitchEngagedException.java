package com.masrufi.framework.domain.murabaha.journey;

public class AgentKillSwitchEngagedException extends RuntimeException {

    private final String agentId;

    public AgentKillSwitchEngagedException(String agentId) {
        super("Murabaha requests blocked: kill switch engaged for agent " + agentId);
        this.agentId = agentId;
    }

    public String getAgentId() {
        return agentId;
    }
}
