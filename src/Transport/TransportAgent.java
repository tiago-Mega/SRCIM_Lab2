package Transport;

import Libraries.ITransport;
import Utilities.Constants;
import Utilities.DFInteraction;

import jade.core.Agent;
import jade.core.behaviours.*;
import java.util.Arrays;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.StringTokenizer;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;
import java.lang.reflect.InvocationTargetException;
import jade.proto.AchieveREResponder;
import jade.domain.FIPANames;
import jade.domain.FIPAException;

/**
* @author Ricardo Silva Peres <ricardo.peres@uninova.pt>
* @author Tiago Mega
*/

public class TransportAgent extends Agent {

    String id;
    String description;
    String[] associatedSkills;

    ITransport myLib;

    boolean busy = false;

    @Override
    protected void setup() {
        Object[] args = this.getArguments();
        this.id = (String) args[0];
        this.description = (String) args[1];

        // Load hardware library dynamically
        try {
            String className = "Libraries." + args[2];
            Class <?> cls = Class.forName(className);
            Object instance = cls.getDeclaredConstructor().newInstance();
            myLib = (ITransport) instance;
            System.out.println(instance);
        } catch (ClassNotFoundException | InstantiationException | IllegalAccessException ex) {
            Logger.getLogger(TransportAgent.class.getName()).log(Level.SEVERE, null, ex);
        } catch (InvocationTargetException | NoSuchMethodException e) {
            throw new RuntimeException(e);
        }

        myLib.init(this);
        this.associatedSkills = myLib.getSkills();
        System.out.println("Transport Deployed: " + this.id + " Executes: " + Arrays.toString(associatedSkills));

        // Register in DF
        registerInDF();

        // Add responder behaviour/s
        this.addTransportResponder();
    }

    /**
    * Register transport service in DF
    */
    private void registerInDF() {
        try{
            DFInteraction.RegisterInDF(this, associatedSkills, Constants.DFSERVICE_TRANSPORT);
            System.out.println("[" + id + "] Registered in DF with Move service");
        } catch (FIPAException e) {
            System.err.println("[" + id + "] Error registering in DF: " + e);
        }
    }

    /**
    * Add transport request responder
    */
    private void addTransportResponder() {
        MessageTemplate template = MessageTemplate.and(MessageTemplate.MatchProtocol(FIPANames.InteractionProtocol.FIPA_REQUEST),
                                                       MessageTemplate.MatchOntology(Constants.ONTOLOGY_MOVE)
        );

        addBehaviour(new AchieveREResponder(this, template) {

            @Override
            protected ACLMessage handleRequest(ACLMessage request) {
                ACLMessage reply = request.createReply();
                System.out.println("[" + id + "] Transport REQUEST from " + request.getSender().getLocalName());
                System.out.println("[" + id + "] Content: " + request.getContent());

                if(!busy) {
                    busy = true;
                    reply.setPerformative(ACLMessage.AGREE);
                    System.out.println("[" + id + "] Agree sent");
                } else {
                    reply.setPerformative(ACLMessage.REFUSE);
                    reply.setContent("Transport is busy");
                    System.out.println("[" + id + "] Refuse sent (busy)");
                }

                return reply;
            }

            @Override
            protected ACLMessage prepareResultNotification(ACLMessage request, ACLMessage response) {

                // Parse request: "Source;GlueStation1"
                String content = request.getContent();
                StringTokenizer tokenizer = new StringTokenizer(content, Constants.TOKEN);

                if(tokenizer.countTokens() != 2) {
                    System.err.println("[" + id + "] Invalid request format: " + content);
                    ACLMessage failure = response.createReply();
                    failure.setPerformative(ACLMessage.FAILURE);
                    failure.setContent("Invalid request format. Expected: from" + Constants.TOKEN + " to");
                    busy = false;
                    return failure;
                }

                String from = tokenizer.nextToken();
                String to = tokenizer.nextToken();

                System.out.println("[" + id + "] transporting: " + from + " -> " + to);

                boolean success = myLib.executeMove(from, to, id);
                ACLMessage result  = request.createReply();

                if(success) {
                    result.setPerformative(ACLMessage.INFORM);
                    result.setContent("Transport completed to " + to);
                    System.out.println("[" + id + "] Transport complete. Now at: " + to);
                } else  {
                    result.setPerformative(ACLMessage.FAILURE);
                    result.setContent("Transport failed");
                    System.err.println("[" + id + "] Transport FAILED");
                }
                busy = false;
                return result;
            }

        });

    }

    @Override
    protected void takeDown() {
        super.takeDown();
    }
}
